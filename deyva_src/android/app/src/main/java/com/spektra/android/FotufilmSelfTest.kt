package com.spektra.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.Log
import kotlin.math.abs

/**
 * FotoFilm 参数自测（r171.9.37）。
 *
 * 由 `am start -n com.spektra.android/.MainActivity --ez fotutest true` 触发，
 * 结果用 `SpektraDiag: fotutest` 一行一项打到 logcat。
 *
 * 目的：确认面板上每个控件**真的**接到了引擎上（不是只有滑杆没有效果）。
 * 做法是拿一张彩色测试图，先渲基准，再改一个参数渲一次，比较像素差与输出尺寸。
 */
object FotufilmSelfTest {

    private const val TAG = "SpektraDiag"

    private fun sampleBitmap(): Bitmap {
        val w = 640; val h = 800
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint()
        // 天空渐变 + 太阳 + 色条 + 细节噪声块
        for (y in 0 until h) {
            val t = y.toFloat() / h
            p.color = android.graphics.Color.rgb((60 + 150 * t).toInt(), (110 + 100 * t).toInt(), (200 - 80 * t).toInt())
            c.drawRect(0f, y.toFloat(), w.toFloat(), (y + 1).toFloat(), p)
        }
        p.color = android.graphics.Color.rgb(255, 235, 120)
        c.drawCircle(w * 0.72f, h * 0.22f, 70f, p)
        val cols = intArrayOf(0xFFD32F2F.toInt(), 0xFF388E3C.toInt(), 0xFF1976D2.toInt(),
            0xFFFBC02D.toInt(), 0xFF8E24AA.toInt(), 0xFF00ACC1.toInt())
        for (i in cols.indices) {
            p.color = cols[i]
            c.drawRect((i * w / cols.size).toFloat(), h * 0.55f, ((i + 1) * w / cols.size).toFloat(), h * 0.75f, p)
        }
        // 高频细节（让锐化/颗粒/光晕有东西可作用）
        val rnd = java.util.Random(7)
        for (i in 0 until 3000) {
            p.color = android.graphics.Color.rgb(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256))
            val x = rnd.nextInt(w); val y = rnd.nextInt(h)
            c.drawRect(x.toFloat(), y.toFloat(), x + 3f, y + 3f, p)
        }
        return b
    }

    private fun diff(a: Bitmap, b: Bitmap, step: Int = 11): Float {
        if (a.width != b.width || a.height != b.height) return -1f
        // 采样比较；片边文字/日期只占几个像素，probe 用 step=1 全采样
        var sum = 0L; var n = 0
        var y = 0
        while (y < a.height) {
            var x = 0
            while (x < a.width) {
                val pa = a.getPixel(x, y); val pb = b.getPixel(x, y)
                sum += abs(((pa ushr 16) and 0xFF) - ((pb ushr 16) and 0xFF)).toLong() +
                    abs(((pa ushr 8) and 0xFF) - ((pb ushr 8) and 0xFF)).toLong() +
                    abs((pa and 0xFF) - (pb and 0xFF)).toLong()
                n++
                x += step
            }
            y += step
        }
        return if (n == 0) 0f else sum.toFloat() / (n * 3)
    }

    /** 只跑 r171.9.40 新增项：日期水印 / SPTV / rfn+rholes 生效条件 / ICC 段数。 */
    fun runFocus(ctx: Context) {
        val src = sampleBitmap()
        val base = FotufilmCfg()
        val t0 = System.currentTimeMillis()
        fun probe(name: String, pre: FotufilmCfg = base, step: Int = 1, change: (FotufilmCfg) -> FotufilmCfg) {
            val a = FotufilmEngine.render(ctx, src, pre, 640) ?: return log(name, "RENDER_FAIL", FotufilmEngine.lastError)
            val b = FotufilmEngine.render(ctx, src, change(pre), 640) ?: return log(name, "RENDER_FAIL", FotufilmEngine.lastError)
            val d = diff(a, b, step)
            val size = if (b.width != a.width || b.height != a.height) "${b.width}x${b.height}" else ""
            log(name, if (d < 0f) "SIZE_CHANGED $size" else "diff=%.3f".format(d) + (if (size.isNotEmpty()) " $size" else ""), "")
            a.recycle(); b.recycle()
        }
        val rb = base.copy(rebateOn = true)
        val rbNum = base.copy(rebateOn = true, rebateFrameNo = 17f)
        probe("rebateFrameNo", base) { it.copy(rebateOn = true, rebateFrameNo = 17f) }
        probe("rebateFNum", rb) { it.copy(rebateFNum = 5.6f) }
        probe("rfn@frameNo17", rbNum) { it.copy(rebateFNum = 5.6f) }
        probe("rebateHoles", rb) { it.copy(rebateHoles = "black") }
        probe("rholes@frameNo17", rbNum) { it.copy(rebateHoles = "black") }
        val rbNumCar = rbNum.copy(rebateCarrier = "black")
        probe("rfn@num+car", rbNumCar) { it.copy(rebateFNum = 5.6f) }
        probe("rholes@num+car", rbNumCar) { it.copy(rebateHoles = "black") }
        probe("rfn@6x7", base.copy(rebateOn = true, rebateFormat = "120_6x7", rebateFrameNo = 17f)) { it.copy(rebateFNum = 5.6f) }
        probe("rholes@6x7", base.copy(rebateOn = true, rebateFormat = "120_6x7", rebateFrameNo = 17f)) { it.copy(rebateHoles = "black") }
        val dateCfg = base.copy(dateOn = true, dateText = "26 12 18")
        val dateRb = rb.copy(dateOn = true, dateText = "26 12 18")
        probe("dateOn@bare", base) { it.copy(dateOn = true, dateText = "26 12 18") }
        probe("dateText@bare", dateCfg) { it.copy(dateText = "99 01 02") }
        probe("dateInk@bare", dateCfg) { it.copy(dateInk = "red") }
        probe("dateEv@bare", dateCfg) { it.copy(dateEv = 1f) }
        probe("dateText@rebate", dateRb) { it.copy(dateText = "99 01 02") }
        probe("dateSize@rebate", dateRb) { it.copy(dateSize = 3f) }
        probe("dateCorner@rebate", dateRb) { it.copy(dateCorner = "tl") }
        probe("dateStyle@rebate", dateRb) { it.copy(dateStyle = "dots") }
        probe("datePlace@rebate", dateRb) { it.copy(datePlacement = "rebate") }
        probe("dateInsetX@rebate", dateRb) { it.copy(dateInsetX = 40f) }
        probe("dateOn@rebate", rb) { it.copy(dateOn = true, dateText = "26 12 18") }
        probe("sptvOn", base) { it.copy(sptvOn = true) }
        val sv = base.copy(sptvOn = true)
        probe("sptvPreset", sv) { it.applySptvPreset("citywalk") }
        probe("sptvAlpha", sv) { it.copy(sptvAlpha = 0.4f) }
        probe("sptvScale", sv) { it.copy(sptvScale = 1.3f) }
        probe("sptvStyle", sv) { it.copy(sptvStyle = "redp") }
        probe("sptvNoBar", sv) { it.copy(sptvBar = false) }
        iccProbe(ctx, src, base)
        Log.i(TAG, "fotutest FOCUS_DONE ${System.currentTimeMillis() - t0} ms")
    }

    private fun iccProbe(ctx: Context, src: Bitmap, base: FotufilmCfg) {
        val iccBmp = FotufilmEngine.render(ctx, src, base, 640)
        if (iccBmp == null) return log("iccProbe", "RENDER_FAIL", FotufilmEngine.lastError ?: "")
        val jpeg = Exporter.encodeBytes(iccBmp, ExportFormat.JPEG, "Display P3", 98, "icc-probe", emptyMap())
        if (jpeg == null) return log("iccProbe", "ENCODE_FAIL", "")
        var segs = 0
        var q = 2
        while (q + 3 < jpeg.size) {
            if ((jpeg[q].toInt() and 0xFF) != 0xFF) break
            var m = q + 1
            while (m < jpeg.size && (jpeg[m].toInt() and 0xFF) == 0xFF) m++
            if (m >= jpeg.size) break
            val marker = jpeg[m].toInt() and 0xFF
            if (marker == 0xDA || marker == 0xD9) break
            val len = ((jpeg[m + 1].toInt() and 0xFF) shl 8) or (jpeg[m + 2].toInt() and 0xFF)
            if (len < 2 || m + 1 + len > jpeg.size) break
            if (marker == 0xE2 && String(jpeg, m + 3, minOf(12, jpeg.size - m - 3), Charsets.ISO_8859_1).startsWith("ICC_PROFILE")) segs++
            q = m + 1 + len
        }
        val f = java.io.File(ctx.getExternalFilesDir(null), "fotu_icc_probe.jpg")
        val ok = runCatching { f.outputStream().use { it.write(jpeg) } }.isSuccess
        log("iccProbe", "iccSegments=$segs jpegBytes=${jpeg.size} saved=$ok", f.absolutePath)
    }

    fun run(ctx: Context) {
        val src = sampleBitmap()
        val base = FotufilmCfg()
        val t0 = System.currentTimeMillis()

        fun probe(name: String, pre: FotufilmCfg = base, step: Int = 11, change: (FotufilmCfg) -> FotufilmCfg) {
            val a = FotufilmEngine.render(ctx, src, pre, 640) ?: return log(name, "RENDER_FAIL", FotufilmEngine.lastError)
            val b = FotufilmEngine.render(ctx, src, change(pre), 640) ?: return log(name, "RENDER_FAIL", FotufilmEngine.lastError)
            val d = diff(a, b, step)
            val size = if (b.width != a.width || b.height != a.height) "${b.width}x${b.height}" else ""
            log(name, if (d < 0f) "SIZE_CHANGED $size" else "diff=%.3f".format(d) + (if (size.isNotEmpty()) " $size" else ""), "")
            a.recycle(); b.recycle()
        }

        // ---- 影调 ----
        probe("exposureEv") { it.copy(exposureEv = 0.6f) }
        probe("highlights") { it.copy(highlights = 0.4f) }
        probe("shadows") { it.copy(shadows = 0.4f) }
        probe("shadowDetail") { it.copy(shadowDetail = 0.5f) }
        probe("highlightDetail") { it.copy(highlightDetail = 0.5f) }
        probe("printCorrection") { it.copy(printCorrection = 0.5f) }
        probe("blackPoint") { it.copy(blackPoint = 0.12f) }
        probe("whitePoint") { it.copy(whitePoint = 0.8f) }
        // ---- 色彩 ----
        probe("saturation") { it.copy(saturation = 1.6f) }
        probe("vibrance") { it.copy(vibrance = 0.5f) }
        probe("warmth") { it.copy(warmth = 0.4f) }
        probe("tint") { it.copy(tint = 0.4f) }
        probe("couplers") { it.copy(couplers = 1.5f) }
        probe("gradeLift") { it.copy(gradeLift = 0.4f) }
        probe("gradeGain") { it.copy(gradeGain = 0.4f) }
        // ---- 冲洗 ----
        probe("preflash") { it.copy(preflash = 0.12f) }
        probe("expiredYears") { it.copy(expiredYears = 8f) }
        probe("bleach") { it.copy(bleach = 0.6f) }
        probe("pushStops") { it.copy(pushStops = 1.0f) }
        probe("filmStrength") { it.copy(filmStrength = 0.5f) }
        // ---- 颗粒 ----
        probe("grain") { it.copy(grain = 1.6f) }
        probe("grainSize") { it.copy(grainSize = 1.6f) }
        val grainOn = base.copy(filmGrain = true)
        probe("filmGrain") { it.copy(filmGrain = true) }
        probe("grainColour", grainOn) { it.copy(grainColour = 0.5f) }
        probe("grainSoft", grainOn) { it.copy(grainSoft = 1.6f) }
        probe("grainR", grainOn) { it.copy(grainR = 0.5f) }
        probe("grainG", grainOn) { it.copy(grainG = 0.5f) }
        probe("grainB", grainOn) { it.copy(grainB = 0.5f) }
        probe("mottle") { it.copy(mottle = 0.5f) }
        // ---- 光晕 ----
        probe("halation") { it.copy(halation = 2.0f) }
        probe("halationColour") { it.copy(halationColour = 0.6f) }
        probe("couplerReach") { it.copy(couplerReach = 1.8f) }
        probe("couplerRG") { it.copy(couplerRG = 1.8f) }
        probe("couplerGB") { it.copy(couplerGB = 1.8f) }
        probe("couplerSelf") { it.copy(couplerSelf = 1.8f) }
        // ---- 镜头 ----
        probe("fringe") { it.copy(fringe = 0.6f) }
        probe("fringeRadius") { it.copy(fringe = 0.6f, fringeRadius = 240f) }
        probe("condenser") { it.copy(condenser = true) }
        // ---- 相纸 ----
        val printerOn = base.copy(printer = true)
        probe("printer") { it.copy(printer = true) }
        probe("printerLamp", printerOn) { it.copy(printerLamp = 3450f) }
        probe("printerM", printerOn) { it.copy(printerM = 0.75f) }
        probe("printerY", printerOn) { it.copy(printerY = 0.85f) }
        probe("printerEv", printerOn) { it.copy(printerEv = 0.6f) }
        probe("printerR", printerOn) { it.copy(printerR = 32f) }
        probe("printerG", printerOn) { it.copy(printerG = 32f) }
        probe("printerB", printerOn) { it.copy(printerB = 32f) }
        probe("printerPreflash", printerOn) { it.copy(printerPreflash = 0.05f) }
        probe("printLight") { it.copy(printLight = "d65") }
        probe("digitalRef") { it.copy(digitalRef = "graded-print") }
        // ---- 光学 view ----
        probe("vTemp") { it.copy(vTemp = 40f) }
        probe("vTint") { it.copy(vTint = 30f) }
        probe("vExp") { it.copy(vExp = 0.6f) }
        probe("vCon") { it.copy(vCon = 40f) }
        probe("vBri") { it.copy(vBri = 30f) }
        probe("vSat") { it.copy(vSat = 40f) }
        probe("vHi") { it.copy(vHi = 30f) }
        probe("vSh") { it.copy(vSh = 30f) }
        probe("vBlk") { it.copy(vBlk = 15f) }
        probe("vWht") { it.copy(vWht = 15f) }
        probe("vVig") { it.copy(vVig = 60f) }
        probe("vSharp") { it.copy(vSharp = 60f) }
        probe("vTex") { it.copy(vTex = 60f) }
        // ---- 补测：某些参数只在特定介质/条件下生效 ----
        val screenCfg = base.copy(mediumId = "screen")
        probe("digitalRef@screen", screenCfg) { it.copy(digitalRef = "graded-print") }
        val cineCfg = base.copy(mediumId = "vision-2383")
        probe("printerR@vision", cineCfg.copy(printer = true)) { it.copy(printerR = 32f) }
        probe("printerG@vision", cineCfg.copy(printer = true)) { it.copy(printerG = 32f) }
        probe("printerB@vision", cineCfg.copy(printer = true)) { it.copy(printerB = 32f) }
        probe("shadowDetail1.0") { it.copy(shadowDetail = 1.0f) }
        probe("highlightDetail1.0") { it.copy(highlightDetail = 1.0f) }
        val toneBase = base.copy(highlights = 0.4f, shadows = 0.4f, exposureEv = 0.3f)
        probe("localTone@tone", toneBase) { it.copy(localTone = false) }
        probe("sd@screen", screenCfg) { it.copy(shadowDetail = 1f) }
        probe("sd@vision", cineCfg) { it.copy(shadowDetail = 1f) }
        probe("hd@screen", screenCfg) { it.copy(highlightDetail = 1f) }
        probe("sd@noTone", base.copy(localTone = false)) { it.copy(shadowDetail = 1f) }
        // ---- r171.9.39: 引擎一片边（rebate）接进第二引擎 ----
        val rb = base.copy(rebateOn = true)
        probe("rebateOn@135", base) { it.copy(rebateOn = true) }
        probe("rebateFog", rb) { it.copy(rebateFog = 2f) }
        probe("rebateLeaks", rb) { it.copy(rebateLeaks = 2f) }
        probe("rebateFrameNo", rb) { it.copy(rebateFrameNo = 17f) }
        probe("rebateFNum", rb) { it.copy(rebateFNum = 5.6f) }
        probe("rebateHoles", rb) { it.copy(rebateHoles = "black") }
        probe("rebateCarrier", rb) { it.copy(rebateCarrier = "black") }
        probe("rebateFormat@6x7", rb) { it.copy(rebateFormat = "120_6x7") }
        probe("rebateSeed", rb) { it.copy(rebateCamSeed = 9f, rebateFrameSeed = 7f) }
        // ---- r171.9.40：rfn / rholes 生效条件复测（上一轮 step=11 漏采片边小字，这里全采样）----
        probe("rebateFNum@full", rb, 1) { it.copy(rebateFNum = 5.6f) }
        probe("rebateHoles@full", rb, 1) { it.copy(rebateHoles = "black") }
        val rbNum = base.copy(rebateOn = true, rebateFrameNo = 17f)
        probe("rfn@frameNo17", rbNum, 1) { it.copy(rebateFNum = 5.6f) }
        probe("rholes@frameNo17", rbNum, 1) { it.copy(rebateHoles = "black") }
        val rb67 = base.copy(rebateOn = true, rebateFormat = "120_6x7")
        probe("rebateHoles@6x7", rb67, 1) { it.copy(rebateHoles = "black") }
        probe("rebateFNum@6x7", rb67, 1) { it.copy(rebateFNum = 5.6f) }
        // ---- r171.9.40：日期水印（上游 appendDateSlots）----
        val dateCfg = base.copy(dateOn = true, dateText = "26 12 18", dateStyle = "lcd")
        probe("dateOn@bare", base, 1) { it.copy(dateOn = true, dateText = "26 12 18") }
        probe("dateText", dateCfg, 1) { it.copy(dateText = "99 01 02") }
        probe("dateSize", dateCfg, 1) { it.copy(dateSize = 3f) }
        probe("dateCorner", dateCfg, 1) { it.copy(dateCorner = "tl") }
        probe("dateStyle", dateCfg, 1) { it.copy(dateStyle = "dots") }
        probe("datePlace", dateCfg, 1) { it.copy(datePlacement = "rebate") }
        probe("dateOn@rebate", rb, 1) { it.copy(dateOn = true, dateText = "26 12 18") }
        // ---- r171.9.40：SPTV 整层叠层 ----
        probe("sptvOn", base, 1) { it.copy(sptvOn = true) }
        val sv = base.copy(sptvOn = true)
        probe("sptvPreset", sv, 1) { it.applySptvPreset("citywalk") }
        probe("sptvAlpha", sv, 1) { it.copy(sptvAlpha = 0.4f) }
        probe("sptvScale", sv, 1) { it.copy(sptvScale = 1.3f) }
        probe("sptvStyle", sv, 1) { it.copy(sptvStyle = "redp") }
        probe("sptvNoBar", sv, 1) { it.copy(sptvBar = false) }
        // ---- r171.9.38 新增/修复项 ----
        probe("gradeEncoded", base.copy(gradeLift = 0.4f, gradeGain = 0.4f)) { it.copy(gradeEncoded = true) }
        val filmB = base.copy(printFrame = "film")
        probe("edgeText", filmB) { it.copy(edgeText = false) }
        probe("pfFrames", filmB) { it.copy(pfFrames = 2f) }
        probe("pfCamera", filmB) { it.copy(pfCamera = "mediumFormatBack") }
        probe("pfMargin", base.copy(printFrame = "paper-4x6")) { it.copy(pfMargin = 8f) }
        probe("pfFx", filmB) { it.copy(pfFx = 0.3f) }
        probe("pfFy", filmB) { it.copy(pfFy = 0.3f) }
        val allowedPush = FotufilmEngine.pushStops(ctx, "portra400")
        Log.i(TAG, "fotutest pushAllowed=" + allowedPush.joinToString(", "))
        val pv = allowedPush.firstOrNull { kotlin.math.abs(it) > 1e-4f }
        if (pv != null) probe("pushStops(valid)", base) { it.copy(pushStops = pv) }
        // ---- 局部色调 / 尺度 ----
        probe("localTone") { it.copy(localTone = false) }
        probe("gaugeMm") { it.copy(gaugeMm = 56f) }
        // ---- 15 种边框 ----
        val kinds = listOf("film", "film-positive", "slide-mount", "paper-4x6", "paper-5x7",
            "paper-8x10", "paper-5x5", "carrier", "emulsion", "white-mount", "black-mount",
            "social-square", "social-portrait", "social-story")
        for (k in kinds) {
            probe("pf:$k") { it.copy(printFrame = k) }
        }
        // ---- r171.9.40：ICC 段验证（导出字节落盘，adb pull 后用 PIL 解析）----
        val iccBmp = FotufilmEngine.render(ctx, src, base, 640)
        if (iccBmp == null) {
            log("iccProbe", "RENDER_FAIL", FotufilmEngine.lastError ?: "")
        } else {
            val jpeg = Exporter.encodeBytes(iccBmp, ExportFormat.JPEG, "Display P3", 98, "icc-probe", emptyMap())
            if (jpeg == null) {
                log("iccProbe", "ENCODE_FAIL", "")
            } else {
                var segs = 0
                var q = 2
                while (q + 3 < jpeg.size) {
                    if ((jpeg[q].toInt() and 0xFF) != 0xFF) break
                    var m = q + 1
                    while (m < jpeg.size && (jpeg[m].toInt() and 0xFF) == 0xFF) m++
                    if (m >= jpeg.size) break
                    val marker = jpeg[m].toInt() and 0xFF
                    if (marker == 0xDA || marker == 0xD9) break
                    val len = ((jpeg[m + 1].toInt() and 0xFF) shl 8) or (jpeg[m + 2].toInt() and 0xFF)
                    if (len < 2 || m + 1 + len > jpeg.size) break
                    if (marker == 0xE2 && String(jpeg, m + 3, minOf(12, jpeg.size - m - 3), Charsets.ISO_8859_1).startsWith("ICC_PROFILE")) segs++
                    q = m + 1 + len
                }
                val f = java.io.File(ctx.getExternalFilesDir(null), "fotu_icc_probe.jpg")
                val ok = runCatching { f.outputStream().use { it.write(jpeg) } }.isSuccess
                log("iccProbe", "iccSegments=$segs jpegBytes=${jpeg.size} saved=$ok", f.absolutePath)
            }
        }
        Log.i(TAG, "fotutest DONE ${System.currentTimeMillis() - t0} ms")
    }

    private fun log(name: String, result: String, extra: String?) {
        Log.i(TAG, "fotutest $name $result" + (if (!extra.isNullOrBlank()) " ($extra)" else ""))
    }
}
