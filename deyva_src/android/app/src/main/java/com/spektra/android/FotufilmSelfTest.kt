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

    /** r171.9.57：只跑柔光镜 / 乳剂层扩散这一组（全量自测约 10 分钟，定位太慢）。 */
    fun runCe(ctx: Context) {
        val src = sampleBitmap()
        val base = FotufilmCfg()
        val t0 = System.currentTimeMillis()
        fun probe(name: String, pre: FotufilmCfg = base, change: (FotufilmCfg) -> FotufilmCfg) {
            val a = FotufilmEngine.render(ctx, src, pre, 640) ?: return log(name, "RENDER_FAIL_A", FotufilmEngine.lastError)
            val b = FotufilmEngine.render(ctx, src, change(pre), 640) ?: return log(name, "RENDER_FAIL_B", FotufilmEngine.lastError)
            log(name, "diff=%.3f".format(diff(a, b, 3)), "")
            a.recycle(); b.recycle()
        }
        for (v in listOf(0.5f, 1.5f, 2.0f, 3.0f)) probe("ce:reach$v") { it.copy(couplerReach = v) }
        for (v in listOf(0.5f, 1.5f, 2.0f, 3.0f)) probe("ce:rg$v") { it.copy(couplerRG = v) }
        for (v in listOf(0.5f, 1.5f, 2.0f, 3.0f)) probe("ce:gb$v") { it.copy(couplerGB = v) }
        for (v in listOf(0.5f, 1.5f, 2.0f, 2.5f, 3.0f)) probe("ce:self$v") { it.copy(couplerSelf = v) }
        for (v in listOf(0.5f, 1.5f, 2.0f)) probe("ce:couplers$v") { it.copy(couplers = v) }
        // 四个旋钮同上限的组合（实际使用场景）
        probe("ce:all2") { it.copy(couplerReach = 2f, couplerRG = 2f, couplerGB = 2f, couplerSelf = 2f) }
        probe("ce:all3") { it.copy(couplerReach = 3f, couplerRG = 3f, couplerGB = 3f, couplerSelf = 3f) }
        for (fam in FotoFilmDiffusion.families) {
            if (fam.id == "none") continue
            for (g in listOf(0.19f, 0.50f)) {
                val a = FotufilmEngine.render(ctx, src, base, 640) ?: continue
                val b = FotufilmEngine.render(ctx, src, base.copy(diffusionFamily = fam.id, diffusionGrade = g), 640) ?: continue
                log("ce:diff:${fam.id}@$g", "diff=%.3f".format(diff(a, b, 3)), "")
                a.recycle(); b.recycle()
            }
        }
        Log.i(TAG, "fotutest CE_DONE ${System.currentTimeMillis() - t0} ms")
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

    /** r171.9.54：只跑边框，落盘每种边框的成片，便于真机逐张目检。 */
    fun runFrames(ctx: Context) {
        val src = sampleBitmap()
        val base = FotufilmCfg()
        val dir = java.io.File(ctx.getExternalFilesDir(null), "fotu-frames")
        dir.mkdirs()
        val cases = listOf(
            "none" to base,
            "film" to base.copy(printFrame = "film"),
            "film-positive" to base.copy(printFrame = "film-positive"),
            "slide-mount" to base.copy(printFrame = "slide-mount", filmId = "velvia50", mediumId = "screen"),
            "paper-4x6" to base.copy(printFrame = "paper-4x6"),
            "paper-5x7" to base.copy(printFrame = "paper-5x7"),
            "paper-8x10" to base.copy(printFrame = "paper-8x10"),
            "paper-5x5" to base.copy(printFrame = "paper-5x5"),
            "carrier" to base.copy(printFrame = "carrier"),
            "emulsion" to base.copy(printFrame = "emulsion"),
            "white-mount" to base.copy(printFrame = "white-mount"),
            "black-mount" to base.copy(printFrame = "black-mount"),
            "social-square" to base.copy(printFrame = "social-square"),
            "social-portrait" to base.copy(printFrame = "social-portrait"),
            "social-story" to base.copy(printFrame = "social-story"),
            // r171.9.55：逐片门/片种验收
            "film-120" to base.copy(printFrame = "film", printFrameGate = "120_6x6"),
            "film-120-2f" to base.copy(printFrame = "film", printFrameGate = "120_6x6", pfFrames = 2f),
            "film-super35" to base.copy(printFrame = "film", printFrameGate = "super35", filmId = "vision500t"),
            "film-16mm" to base.copy(printFrame = "film", printFrameGate = "16mm", filmId = "vision500t"),
            "film-super8" to base.copy(printFrame = "film", printFrameGate = "super8"),
            "film-4x5" to base.copy(printFrame = "film", printFrameGate = "4x5", filmId = "fp4plus125"),
            "film-instaxmini" to base.copy(printFrame = "film", printFrameGate = "instax-mini", filmId = "instaxmini", mediumId = "screen"),
            "film-instaxwide" to base.copy(printFrame = "film", printFrameGate = "instax-wide", filmId = "instaxwide", mediumId = "screen"),
            "film-reversal" to base.copy(printFrame = "film", printFrameGate = "135", filmId = "velvia50", mediumId = "screen"),
            "film-reversal-120" to base.copy(printFrame = "film", printFrameGate = "120_6x6", filmId = "velvia50", mediumId = "screen"),
            "film-2f" to base.copy(printFrame = "film", printFrameGate = "135", pfFrames = 2f),
            "film-mfback" to base.copy(printFrame = "film", printFrameGate = "135", pfCamera = "mediumFormatBack"),
            "film-notext" to base.copy(printFrame = "film", edgeText = false),
            "film-fx" to base.copy(printFrame = "film", printFrameGate = "120_6x6", pfFx = 0.6f, pfFy = -0.5f),
            "film-mono" to base.copy(printFrame = "film", filmId = "trix400"),
        )
        for ((k, cfg) in cases) {
            val bmp = FotufilmEngine.render(ctx, src, cfg, 640)
            if (bmp == null) {
                log("frame:$k", "RENDER_FAIL", FotufilmEngine.lastError ?: "")
                continue
            }
            val f = java.io.File(dir, "$k.jpg")
            val ok = runCatching { java.io.FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) } }.isSuccess
            log("frame:$k", "${bmp.width}x${bmp.height} saved=$ok", f.absolutePath)
            bmp.recycle()
        }
        Log.i(TAG, "fotutest FRAMES_DONE")
    }

    /**
     * r171.9.56 新增项验收：柔光镜组 / 扫描底片倒相 / fuji200/fuji400 缺失胶片 / 真 16 位 TIFF / 连续显影边框。
     * 结果落盘到 filesDir/fotu-new，并逐项打 `fotunew ...` 日志。
     */
    fun runNew(ctx: Context) {
        val src = sampleBitmap()
        val base = FotufilmCfg()
        val dir = java.io.File(ctx.getExternalFilesDir(null), "fotu-new")
        dir.mkdirs()
        fun save(name: String, bmp: Bitmap) {
            val f = java.io.File(dir, "$name.jpg")
            val ok = runCatching {
                java.io.FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 93, it) }
            }.isSuccess
            log("new:$name", "${bmp.width}x${bmp.height} saved=$ok", f.absolutePath)
        }
        val a = FotufilmEngine.render(ctx, src, base, 640)
        if (a == null) { log("new:base", "RENDER_FAIL", FotufilmEngine.lastError); return }

        // ---- 柔光镜组 ----
        for (fam in FotoFilmDiffusion.families) {
            if (fam.id == "none") continue
            val c = base.copy(diffusionFamily = fam.id, diffusionGrade = 0.32f)
            val b = FotufilmEngine.render(ctx, src, c, 640)
            if (b == null) { log("new:diff:${fam.id}", "RENDER_FAIL", FotufilmEngine.lastError); continue }
            log("new:diff:${fam.id}", "diff=%.3f".format(diff(a, b, 3)), fam.label)
            if (fam.id == "pro-mist" || fam.id == "black-glimmerglass") save("diff-${fam.id}", b)
            b.recycle()
        }
        for ((g, lbl) in FotoFilmDiffusion.grades) {
            val c = base.copy(diffusionFamily = "pro-mist", diffusionGrade = g)
            val b = FotufilmEngine.render(ctx, src, c, 640)
            if (b != null) { log("new:grade:$lbl", "diff=%.3f".format(diff(a, b, 3)), ""); b.recycle() }
        }
        val diffCfg = base.copy(diffusionFamily = "pro-mist", diffusionGrade = 0.32f)
        val d0 = FotufilmEngine.render(ctx, src, diffCfg, 640)
        if (d0 != null) {
            val b = FotufilmEngine.render(ctx, src, diffCfg.copy(diffusionStrength = 0.5f), 640)
            if (b != null) { log("new:diffStrength", "diff=%.3f".format(diff(a, b, 3)), ""); b.recycle() }
            val c = FotufilmEngine.render(ctx, src, diffCfg.copy(diffusionFocal = 100f), 640)
            if (c != null) { log("new:diffFocal", "diff=%.3f".format(diff(d0, c, 3)), ""); c.recycle() }
            save("diff-pro-mist-framed", FotufilmEngine.render(ctx, src, diffCfg.copy(printFrame = "film"), 640) ?: d0)
            d0.recycle()
        }

        // ---- 扫描底片工作流：先造一张带橙罩的负片（物理上 = 正片倒相） ----
        val neg = makeNegative(src)
        save("scan-input-negative", neg)
        val scanCfg = base.copy(scanNegative = true)
        val pos = FotufilmEngine.render(ctx, neg, scanCfg, 640)
        if (pos != null) {
            log("new:scanNegative", "${pos.width}x${pos.height} diffVsSrc=%.3f".format(diff(src, pos, 7)), "")
            save("scan-positive", pos)
            val posFrame = FotufilmEngine.render(ctx, neg, scanCfg.copy(printFrame = "film"), 640)
            if (posFrame != null) {
                log("new:scanNegative+film", "${posFrame.width}x${posFrame.height}", ""); save("scan-positive-film", posFrame); posFrame.recycle()
            }
            pos.recycle()
        } else log("new:scanNegative", "RENDER_FAIL", FotufilmEngine.lastError)
        neg.recycle()

        // ---- 缺失胶片 fuji200 / fuji400 ----
        for (id in listOf("fuji200", "fuji400")) {
            val st = FotufilmCatalog.film(id)
            val c = base.copy(filmId = id)
            val b = FotufilmEngine.render(ctx, src, c, 640)
            if (b == null) { log("new:stock:$id", "RENDER_FAIL stockFound=${st != null && st.id == id} ${FotufilmEngine.lastError}", ""); continue }
            log("new:stock:$id", "name=${st?.name} diffVsPortra=%.3f".format(diff(a, b, 5)) + " media=${FotufilmEngine.mediaFor(id).size}", "")
            save("stock-$id", b); b.recycle()
        }

        // ---- 真 16 位：宿主 .tif → sRGB 16 位 → 边框合成 ----
        val cfg16 = base.copy(printFrame = "film", diffusionFamily = "black-pro-mist", diffusionGrade = 0.19f)
        val f16 = FotufilmEngine.render16(ctx, src, cfg16, 640)
        if (f16 == null) {
            log("new:tiff16", "RENDER_FAIL", FotufilmEngine.lastError ?: "")
        } else {
            // 统计 16 位码值：真 16 位里大量值不是 257 的倍数（256 级 = 8 位放大）
            var nonMult = 0; var n = 0
            val holeW = 320; val holeH = 400 // 中央照片区抽样（640x800 中段）
            for (y in 200 until 600 step 3) for (x in 160 until 480 step 3) {
                for (ch in 0..2) {
                    val v = f16.px[(y * f16.w + x) * 4 + ch].toInt() and 0xFFFF
                    if (v % 257 != 0) nonMult++
                    n++
                }
            }
            val tif = java.io.File(dir, "compose-16bit.tif")
            val ok = runCatching {
                java.io.FileOutputStream(tif).use { os -> Exporter.tiff16ToStream(f16, null, os) }
            }.getOrDefault(false)
            log("new:tiff16", "${f16.w}x${f16.h} non8bit=$nonMult/$n saved=$ok bytes=${tif.length()}", tif.absolutePath)
            val f16plain = FotufilmEngine.render16(ctx, src, base, 640)
            if (f16plain != null) {
                var non2 = 0; var n2 = 0
                for (y in 200 until 600 step 3) for (x in 160 until 480 step 3) {
                    for (ch in 0..2) {
                        val v = f16plain.px[(y * f16plain.w + x) * 4 + ch].toInt() and 0xFFFF
                        if (v % 257 != 0) non2++
                        n2++
                    }
                }
                val t2 = java.io.File(dir, "plain-16bit.tif")
                val ok2 = runCatching { java.io.FileOutputStream(t2).use { os -> Exporter.tiff16ToStream(f16plain, null, os) } }.getOrDefault(false)
                log("new:tiff16:plain", "${f16plain.w}x${f16plain.h} non8bit=$non2/$n2 saved=$ok2 bytes=${t2.length()}", t2.absolutePath)
            }
        }

        // ---- 连续显影边框：film / film-positive 新旧对照落盘 ----
        for (k in listOf("film", "film-positive")) {
            val b = FotufilmEngine.render(ctx, src, base.copy(printFrame = k), 640)
            if (b != null) { save("strip-$k", b); b.recycle() }
        }
        a.recycle()
        Log.i(TAG, "fotunew NEW_DONE")
    }

    /** 制一张带 C-41 橙罩的负片输入：线性光倒相后套上片基透过色，再编码回 sRGB。 */
    private fun makeNegative(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        fun dec(c: Int): Float {
            val v = c / 255f
            return if (v <= 0.04045f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
        }
        fun enc(v: Float): Int {
            val c = v.coerceIn(0f, 1f)
            val e = if (c <= 0.0031308f) c * 12.92f else 1.055f * Math.pow(c.toDouble(), 1.0 / 2.4).toFloat() - 0.055f
            return (e * 255f).coerceIn(0f, 255f).toInt()
        }
        // 片基透过率（橙罩）取一个典型 C-41 值：R 高、B 低
        val baseR = 0.86f; val baseG = 0.56f; val baseB = 0.28f
        for (i in px.indices) {
            val p = px[i]
            val r = dec((p ushr 16) and 0xFF)
            val g = dec((p ushr 8) and 0xFF)
            val b = dec(p and 0xFF)
            // 负片密度 = 高光处最密（透射低）；加片基透过色
            val nr = baseR * (1f - r) + 0.012f
            val ng = baseG * (1f - g) + 0.012f
            val nb = baseB * (1f - b) + 0.012f
            px[i] = (0xFF shl 24) or (enc(nr) shl 16) or (enc(ng) shl 8) or enc(nb)
        }
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    fun run(ctx: Context) {
        val src = sampleBitmap()
        val base = FotufilmCfg()
        val t0 = System.currentTimeMillis()

        // r171.9.68：验证 PhotonCamera 的 native stacker 库能在真机加载。
        // 这一步只 touching class 初始化（System.loadLibrary + 一次 create/release 探针），
        // 不跑实际堆栈；能加载说明 .so 与依赖 libomp 已随 APK 正确安装。
        val photonOk = try {
            com.hinnka.mycamera.processor.MultiFrameStacker.available
        } catch (t: Throwable) {
            false
        }
        log("photonNativeLib", if (photonOk) "loaded" else "UNAVAILABLE", "")

        // Photon native DCP 解析器：用系统里那份测试 DCP 走一次 native 解析，
        // 验证 DNG SDK 那条路径能读出色矩阵（不依赖自写的 TIFF 扫描）。
        val dcpNative = runCatching {
            val f = java.io.File("/sdcard/Download/test.dcp")
            if (!f.exists()) "no-file"
            else {
                val json = com.hinnka.mycamera.raw.DcpNativeBridge.parseDcpToJson(f.absolutePath)
                val o = org.json.JSONObject(json)
                val hasMatrix = o.optJSONArray("colorMatrix1") != null ||
                    o.optJSONArray("forwardMatrix1") != null
                if (hasMatrix) "ok matrix=${o.optString("profileName")}" else "no-matrix"
            }
        }.getOrElse { "ERR ${it.javaClass.simpleName}: ${it.message ?: ""}" }
        log("photonDcpNative", dcpNative, "")

        // r171.9.75：真正跑一次 Photon 原生多帧堆栈 —— 用同一张样图编码成 4 份
        // JPEG 喂进去，验证 JPEG→YUV420→native stack→JPEG 整条链能出片。
        val photonStack = try {
            val ba = java.io.ByteArrayOutputStream()
            src.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, ba)
            val one = ba.toByteArray()
            val t = System.currentTimeMillis()
            val outBytes = com.hinnka.mycamera.processor.MultiFrameStacker
                .stackJpegs(listOf(one, one, one, one), 1)
            if (outBytes == null) "FAIL null"
            else {
                val out = android.graphics.BitmapFactory.decodeByteArray(outBytes, 0, outBytes.size)
                "ok ${out?.width}x${out?.height} ${outBytes.size}B ${System.currentTimeMillis() - t}ms"
            }
        } catch (t: Throwable) {
            "ERR ${t.javaClass.simpleName}: ${t.message ?: ""}"
        }
        log("photonStackRun", photonStack, "")

        // r81：照搬的 Photon DnCNN 降噪 —— 验证 dncnn.tflite 能加载 + native 前后处理 + 推理出片。
        val dnnProbe = try {
            val t = System.currentTimeMillis()
            val est = com.hinnka.mycamera.ml.DnCNNDenoiseEstimator(ctx)
            val out = kotlinx.coroutines.runBlocking {
                est.denoisePatchwise(src, strength = 0.5f)
            }
            est.close()
            if (out == null) "FAIL null"
            else "ok ${out.width}x${out.height} ${System.currentTimeMillis() - t}ms"
        } catch (t: Throwable) {
            "ERR ${t.javaClass.simpleName}: ${t.message ?: ""}"
        }
        log("photonDnnRun", dnnProbe, "")

        // r81：照搬的 Photon 深度虚化 —— 验证 midas.tflite + OGL guided filter 出片。
        val bokehProbe = try {
            val t = System.currentTimeMillis()
            val bp = com.hinnka.mycamera.processor.DepthBokehProcessor(ctx)
            val out = kotlinx.coroutines.runBlocking {
                bp.applyHighQualityBokeh("selftest", src, 0.5f, 0.5f, 2.8f)
            }
            bp.close()
            "ok ${out.width}x${out.height} ${System.currentTimeMillis() - t}ms"
        } catch (t: Throwable) {
            "ERR ${t.javaClass.simpleName}: ${t.message ?: ""}"
        }
        log("photonBokehRun", bokehProbe, "")

        // r82：验证观片台降噪入口的完整链路：样图→content Uri→DnDenoise→新片 Uri。
        val dnUiProbe = try {
            val dir = java.io.File(ctx.filesDir, "exports").apply { mkdirs() }
            val f = java.io.File(dir, "dn_src_${System.currentTimeMillis()}.jpg")
            f.outputStream().use { s -> src.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, s) }
            val inUri = androidx.core.content.FileProvider.getUriForFile(
                ctx, "${ctx.packageName}.fileprovider", f
            )
            val t = System.currentTimeMillis()
            val outUri = kotlinx.coroutines.runBlocking {
                DnDenoise.denoise(ctx, inUri)
            }
            if (outUri == null) "FAIL null"
            else "ok $outUri ${System.currentTimeMillis() - t}ms"
        } catch (t: Throwable) {
            "ERR ${t.javaClass.simpleName}: ${t.message ?: ""}"
        }
        log("dnUiRun", dnUiProbe, "")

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
        // ---- 分级调色板（三段 × 冷暖 / 绿品 / 明暗，九个配置槽） ----
        probe("gradeShadowsWarmth") { it.copy(gradeShadowsWarmth = 0.5f) }
        probe("gradeShadowsTint") { it.copy(gradeShadowsTint = 0.5f) }
        probe("gradeShadowsLevel") { it.copy(gradeShadowsLevel = 0.5f) }
        probe("gradeMidtonesWarmth") { it.copy(gradeMidtonesWarmth = 0.5f) }
        probe("gradeMidtonesTint") { it.copy(gradeMidtonesTint = 0.5f) }
        probe("gradeMidtonesLevel") { it.copy(gradeMidtonesLevel = 0.5f) }
        probe("gradeHighlightsWarmth") { it.copy(gradeHighlightsWarmth = 0.5f) }
        probe("gradeHighlightsTint") { it.copy(gradeHighlightsTint = 0.5f) }
        probe("gradeHighlightsLevel") { it.copy(gradeHighlightsLevel = 0.5f) }
        val graded = base.copy(
            gradeShadowsWarmth = -0.6f, gradeShadowsLevel = 0.3f,
            gradeMidtonesTint = 0.5f, gradeMidtonesLevel = -0.2f,
            gradeHighlightsWarmth = 0.5f, gradeHighlightsTint = -0.4f, gradeHighlightsLevel = 0.3f,
        )
        probe("gradeEncodedBands", graded) { it.copy(gradeEncoded = true) }
        probe("gradeLevelsPack", graded) { it.copy(blackPoint = 0.12f, whitePoint = 0.82f) }
        probe("gradeTrioCombined") { it.copy(gradeMidtonesLevel = 0.4f, gradeShadowsTint = -0.4f, gradeHighlightsWarmth = 0.4f) }
        // ---- r171.9.61：调色板实时预览（底片 + 查表）与宿主整帧分级逐像素对照 ----
        run {
            val lutCfg = graded
            val baseNG = FotufilmEngine.render(ctx, src, FotoFilmGrade.withoutGrade(lutCfg), 640)
            val direct = FotufilmEngine.render(ctx, src, lutCfg, 640)
            if (baseNG != null && direct != null) {
                val lt0 = System.currentTimeMillis()
                val live = FotoFilmGrade.applyPreview(baseNG, lutCfg)
                val lms = System.currentTimeMillis() - lt0
                if (live != null) {
                    log("gradeLiveLUT", "diff=%.4f live=%dx%d %dms".format(diff(direct, live, 1), live.width, live.height, lms), "")
                    live.recycle()
                } else log("gradeLiveLUT", "NULL", "")
                baseNG.recycle(); direct.recycle()
            } else log("gradeLiveLUT", "RENDER_FAIL", FotufilmEngine.lastError ?: "")
            // 编码空间 + 输出色阶
            val encCfg = graded.copy(gradeEncoded = true, blackPoint = 0.1f, whitePoint = 0.85f)
            val b2 = FotufilmEngine.render(ctx, src, FotoFilmGrade.withoutGrade(encCfg), 640)
            val d2 = FotufilmEngine.render(ctx, src, encCfg, 640)
            if (b2 != null && d2 != null) {
                val live2 = FotoFilmGrade.applyPreview(b2, encCfg)
                if (live2 != null) {
                    log("gradeLiveLUT:encodedLevels", "diff=%.4f".format(diff(d2, live2, 1)), "")
                    live2.recycle()
                } else log("gradeLiveLUT:encodedLevels", "NULL", "")
                b2.recycle(); d2.recycle()
            } else log("gradeLiveLUT:encodedLevels", "RENDER_FAIL", FotufilmEngine.lastError ?: "")
            // 扫描负片（不经宿主）里的分级
            val neg = makeNegative(src)
            val n0 = FotufilmEngine.render(ctx, neg, base.copy(scanNegative = true), 640)
            val n1 = FotufilmEngine.render(ctx, neg, base.copy(scanNegative = true, gradeMidtonesLevel = 0.4f, gradeShadowsWarmth = 0.4f), 640)
            if (n0 != null && n1 != null) {
                log("gradeScanNegative", "diff=%.3f".format(diff(n0, n1, 1)), "")
                val n0lut = FotoFilmGrade.applyPreview(n0, base.copy(gradeMidtonesLevel = 0.4f, gradeShadowsWarmth = 0.4f))
                if (n0lut != null) {
                    log("gradeScanNegative:lut", "diff=%.4f".format(diff(n1, n0lut, 1)), "")
                    n0lut.recycle()
                } else log("gradeScanNegative:lut", "NULL", "")
                n0.recycle(); n1.recycle()
            } else log("gradeScanNegative", "RENDER_FAIL", FotufilmEngine.lastError ?: "")
            neg.recycle()
            // 引擎一 Layer2 三段调色板（与引擎二同式）
            val g1 = Layer2.Cfg(gShW = 0.4f, gShL = 0.3f, gMdT = 0.5f, gMdL = -0.2f, gHiW = -0.5f, gHiT = 0.4f)
            val t1 = System.currentTimeMillis()
            val o1 = Layer2.apply(src, g1)
            log("layer2Grade", "diff=%.3f %dms %dx%d touched=%s".format(
                diff(src, o1, 1), System.currentTimeMillis() - t1, o1.width, o1.height, g1.touched(5).toString()), "")
            // 中性时必须 isIdentity（零开销）且 JSON 往返保留字段
            val g1rt = Layer2.Cfg.fromJson(g1.toJson())
            log("layer2Grade:roundtrip", "equal=${g1rt == g1} neutralId=${Layer2.Cfg().isIdentity} activeId=${g1.isIdentity}", "")
        }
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
        // r171.9.57：乳剂层扩散改为 v² 映射 + 抑制强度联动，按面板真实档位抽测
        probe("couplerReach0.5") { it.copy(couplerReach = 0.5f) }
        probe("couplerReach1.5") { it.copy(couplerReach = 1.5f) }
        probe("couplerReach2") { it.copy(couplerReach = 2.0f) }
        probe("couplerReach3") { it.copy(couplerReach = 3.0f) }
        probe("couplerRG2") { it.copy(couplerRG = 2.0f) }
        probe("couplerGB2") { it.copy(couplerGB = 2.0f) }
        probe("couplerSelf0.5") { it.copy(couplerSelf = 0.5f) }
        probe("couplerSelf2") { it.copy(couplerSelf = 2.0f) }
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
        // ---- r171.9.60：白平衡 / 光源照度 / Wratten / 片幅 / 几何 / 选区 / 扫描扩展 / 自动影调 ----
        probe("wbKelvin") { it.copy(wbKelvin = 3200f) }
        probe("wbTint") { it.copy(wbTint = 40f) }
        probe("sceneLight@tungsten") { it.copy(sceneLight = "tungsten3200") }
        probe("sceneLight@custom") { it.copy(sceneLight = "custom", sceneKelvin = 4000f) }
        probe("wbStackWarmthTint") { it.copy(wbKelvin = 5000f, warmth = 0.3f, tint = 0.2f) }
        for (f in FotoFilmBalance.FILTERS) probe("wratten:${f.id}") { it.copy(wrattenFilter = f.id) }
        probe("filmFormat:135") { it.copy(filmFormat = "135") }
        probe("filmFormat:120_6x6") { it.copy(filmFormat = "120_6x6") }
        probe("filmFormat:16mm") { it.copy(filmFormat = "16mm") }
        probe("geoRotate90") { it.copy(geoRotate = 90) }
        probe("geoFlipH") { it.copy(geoFlipH = true) }
        probe("geoFlipV") { it.copy(geoFlipV = true) }
        probe("geoStraighten5") { it.copy(geoStraighten = 5f) }
        probe("geoPerspV") { it.copy(geoPerspV = 0.5f) }
        probe("geoPerspH") { it.copy(geoPerspH = 0.5f) }
        probe("sel:colourEv") { it.copy(selOn = true, selU = 0.25f, selV = 0.30f, selEv = -0.8f) }
        probe("sel:lightShadows") { it.copy(selOn = true, selKind = "light", selU = 0.5f, selV = 0.2f, selShadows = 0.6f) }
        probe("sel:rangeTight") { it.copy(selOn = true, selEv = -0.8f, selRange = 0.06f) }
        probe("sel:softHard") { it.copy(selOn = true, selEv = -0.8f, selSoft = 0.1f) }
        probe("sel:noop") { it.copy(selOn = true) }
        val scanB = base.copy(scanNegative = true)
        probe("scanContrast", scanB) { it.copy(scanContrast = 1.1f) }
        probe("scanLight@halogen", scanB) { it.copy(scanLight = "halogen") }
        probe("scanNeutralize", scanB) { it.copy(scanNeutralize = 1f) }
        probe("scanTrimLow", scanB) { it.copy(scanTrimLow = 0.3f) }
        probe("scanTrimHigh", scanB) { it.copy(scanTrimHigh = 0.3f) }
        // 16 位路径的选区合成（render16 走 composite16）
        val f16a = FotufilmEngine.render16(ctx, src, base, 640)
        val f16b = FotufilmEngine.render16(ctx, src, base.copy(selOn = true, selU = 0.25f, selV = 0.30f, selEv = -0.8f), 640)
        if (f16a != null && f16b != null) {
            var sum = 0L; var n = 0
            var i = 0
            val step = 4 * 17
            while (i + 2 < f16a.px.size) {
                for (ch in 0..2) {
                    sum += kotlin.math.abs((f16a.px[i + ch].toInt() and 0xFFFF) - (f16b.px[i + ch].toInt() and 0xFFFF)).toLong()
                    n++
                }
                i += step
            }
            log("sel16bit", "diff16=%.1f".format(if (n == 0) 0f else sum.toFloat() / n), "")
        } else log("sel16bit", "RENDER_FAIL", FotufilmEngine.lastError ?: "")
        val fit = FotoFilmAutoAdjust.fit(ctx, src, base, 480)
        log("autoAdjust", "ok=${fit.ok} ev=%.2f hi=%.2f sh=%.2f med=%.3f->%.3f p02=%.3f p98=%.3f".format(
            fit.ev, fit.highlights, fit.shadows, fit.medianBefore, fit.medianAfter, fit.p02, fit.p98), fit.note)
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
        runOss(ctx, src, base)
        Log.i(TAG, "fotutest DONE ${System.currentTimeMillis() - t0} ms")
    }

    /** r171.9.101：开源组件全项联动自测——每个控件单独扰动都应产生可测差异。 */
    private fun runOss(ctx: Context, src: Bitmap, base: FotufilmCfg) {
        val prevAllowed = FotoFilmDiffusion.shitsukanAllowed
        FotoFilmDiffusion.shitsukanAllowed = true
        try {
            val sh = base.copy(diffusionFamily = "shitsukan", diffusionGrade = 0.32f)
            val shBase = FotufilmEngine.render(ctx, src, sh, 640)
            if (shBase == null) {
                log("oss:shitsukan:base", "RENDER_FAIL", FotufilmEngine.lastError)
            } else {
                listOf<Pair<String, (FotufilmCfg) -> FotufilmCfg>>(
                    "threshold" to { it.copy(shitsukanThreshold = 1.20f) },
                    "softness" to { it.copy(shitsukanSoftness = 0.60f) },
                    "bloomGain" to { it.copy(shitsukanBloomGain = 2.20f) },
                    "radius" to { it.copy(shitsukanRadius = 2.20f) },
                    "veil" to { it.copy(shitsukanVeil = 0.30f) },
                    "blackSuppress" to { it.copy(shitsukanBlackSuppress = 0.10f) },
                    "highlightStart" to { it.copy(shitsukanHighlightStart = 0.10f) },
                    "desat" to { it.copy(shitsukanDesat = 0.90f) },
                ).forEach { (name, mutate) ->
                    val b = FotufilmEngine.render(ctx, src, mutate(sh), 640)
                    log("oss:shitsukan:$name", if (b == null) "RENDER_FAIL" else "diff=%.3f".format(diff(shBase, b, 3)), "")
                    b?.recycle()
                }
                shBase.recycle()
            }
        } finally {
            FotoFilmDiffusion.shitsukanAllowed = prevAllowed
        }

        val st0 = OssState()
        val ref = OssColorLab.apply(ctx, src, st0, emptyList())
        fun colorProbe(name: String, st: OssState, bands: FloatArray? = null) {
            val b = OssColorLab.apply(ctx, src, st, emptyList(), false, bands)
            log("oss:color:$name", "diff=%.3f".format(diff(ref, b, 3)), if (b === ref) "NOOP" else "")
            if (b !== ref) b.recycle()
        }
        colorProbe("oklabL", st0.copy(oklab = true, oklabL = 0.15f))
        colorProbe("oklabC", st0.copy(oklab = true, oklabC = 1.60f))
        colorProbe("oklabH", st0.copy(oklab = true, oklabH = 90f))
        colorProbe("bird", st0.copy(bird = true, birdIndex = 2, birdStrength = 0.8f))
        colorProbe("birdNoSkinProtect", st0.copy(bird = true, birdIndex = 2, birdStrength = 0.8f, skinProtect = false))
        colorProbe("illuminantD50", st0.copy(illuminant = "D50", illuminantStrength = 1f))
        colorProbe("illuminantA", st0.copy(illuminant = "A", illuminantStrength = 1f))
        colorProbe("illuminantF11", st0.copy(illuminant = "F11", illuminantStrength = 1f))
        val paperBands = FloatArray(31) { i -> if (i in 12..20) 0.85f else 0.08f }
        colorProbe("paperBands", st0.copy(paperEnabled = true), paperBands)
        val m = illuminantMatrix("A")
        log("oss:illuminantMatrix:A", "finite=${m.all { it.isFinite() }}", "")
        if (ref !== src) ref.recycle()
        val prevModel = com.hinnka.mycamera.processor.DepthBokehProcessor.preferredModel
        try {
            com.hinnka.mycamera.processor.DepthBokehProcessor.preferredModel =
                com.hinnka.mycamera.ml.DepthEstimator.MODEL_DEPTH_ANYTHING_V2
            com.hinnka.mycamera.processor.DepthBokehProcessor.warmup()
            log("oss:depth:DA-V2", com.hinnka.mycamera.processor.DepthBokehProcessor.modelStatus(), "")
        } finally {
            com.hinnka.mycamera.processor.DepthBokehProcessor.preferredModel = prevModel
            com.hinnka.mycamera.processor.DepthBokehProcessor.warmup()
        }
    }

    private fun log(name: String, result: String, extra: String?) {
        Log.i(TAG, "fotutest $name $result" + (if (!extra.isNullOrBlank()) " ($extra)" else ""))
    }
}
