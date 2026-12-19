package com.spektra.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * FotoFilm 印刷边框合成器（按 DhaliwalX/fotufilm-engine 的物理模型在客户端重建）。
 *
 * 布局和材料坐标与上游 `PrintFramePlacement` 一致：毫米坐标原点在左下、y 向上；
 * 照片整数像素落位（不重采样），片基/相纸/卡纸是材料色，齿孔是冲模轮廓，
 * 厂印与 DX 码按 `FilmEdgePrinting` 的毫米数据落在参考条坐标（x 沿传输、y 横向）。
 */
object FotoFilmPrintFrame {

    private const val TAG = "FotoFilmPrintFrame"

    @Volatile private var metaLoaded = false
    @Volatile private var meta: JSONObject? = null
    @Volatile private var grainTile: Bitmap? = null

    private data class Stock(
        val name: String,
        val nativeFormat: String,
        val reversal: Boolean,
        val monochrome: Boolean,
        val baseRGB: IntArray,
        val inkRGB: IntArray,
        val posBaseRGB: IntArray,
        val posInkRGB: IntArray,
        val notches: List<Notch>,
        val edges: List<JSONObject>,
    )

    private data class Notch(val position: Double, val width: Double, val depth: Double)

    private data class Perf(
        val w: Double, val h: Double, val radius: Double, val edge: Double,
        val bell: Boolean = false,
    )

    // 冲模尺寸：w 横跨片宽方向，h 沿传输方向（PrintFrame.swift PerforationDimensions）。
    private val PERF_KS = Perf(2.794, 1.981, 0.51, 2.01)
    private val PERF_BH = Perf(2.794, 1.854, 0.0, 2.01, bell = true)
    private val PERF_16 = Perf(1.829, 1.270, 0.25, 0.914)
    private val PERF_8 = Perf(0.914, 1.143, 0.13, 0.51)

    private data class Geom(
        val widthMM: Double,
        val heightMM: Double,
        val ax: Double,
        val ay: Double,
        val aw: Double,
        val ah: Double,
        val perf: Perf?,
        val pitchMM: Double,
        val rows: Int,
        val horizontal: Boolean,
        val instant: Boolean,
        val sheet: Boolean,
        val frames: Int = 1,
        val exposesEdges: Boolean = false,
    ) {
        /** 一卷上能跨几格曝光：135 与 120 静片（横向传输或无齿孔），电影片门和页片/一次成像不跨。 */
        val spansFrames: Boolean get() = !sheet && !instant && (horizontal || perf == null)

        /** 135 在 120 后背里露到两边（开齿孔、露厂印）。 */
        val opensToEdges: Boolean get() = horizontal && !sheet && !instant

        fun exposingEdges(): Geom =
            if (!opensToEdges || exposesEdges) this
            else copy(ay = 0.0, ah = heightMM, exposesEdges = true)

        fun spanning(count: Int): Geom {
            val n = if (spansFrames) count.coerceIn(1, 4) else 1
            if (n == frames) return this
            val length = (if (horizontal) widthMM else heightMM) / frames
            val open = (if (horizontal) aw else ah) - (frames - 1) * length
            val span = n * length
            val opening = open + (n - 1) * length
            val cut = copy(
                widthMM = if (horizontal) span else widthMM,
                heightMM = if (horizontal) heightMM else span,
                aw = if (horizontal) opening else aw,
                ah = if (horizontal) ah else opening,
                frames = n,
            )
            return if (exposesEdges) cut.exposingEdges() else cut
        }
    }

    private data class Sheet(
        val widthMM: Double, val heightMM: Double,
        val marginMM: Double, val rebateMM: Double,
    )

    private data class Social(val aspectW: Double, val aspectH: Double, val margin: Double)
    private data class Mount(val mountMM: Double, val aw: Double, val ah: Double, val radiusMM: Double)

    private data class Mark(val text: String, val x: Double, val y: Double, val w: Double, val h: Double)
    private data class Bar(val x: Double, val y: Double, val w: Double, val h: Double)

    /**
     * 布局结果。`imgX/imgY` 是上游 `PrintFramePlacement.Rect`：输出像素坐标、原点左下、y 向上。
     * 绘制到屏幕（左上原点）时 y 需换成 `height - imgY - imgH`。
     */
    private data class Plan(
        val frame: String,
        val width: Int,
        val height: Int,
        val imgX: Int,
        val imgY: Int,
        val imgW: Int,
        val imgH: Int,
        val scale: Double,
        val rotated: Boolean,
        val geo: Geom?,
        val sheet: Sheet?,
        val social: Social?,
        val mount: Mount?,
        val baseColor: Int,
        val cutoutColor: Int,
        val inkColor: Int,
        val marks: List<Mark>,
        val bars: List<Bar>,
        val crop: Rect?,
        val bandPx: Int = 0,
        /** 一次成像（Instax）：片框是干净的白色相纸边，不是显影片基（不能铺片基纹理/颗粒）。 */
        val instant: Boolean = false,
        /** 相纸/相夹的 RC 绒面微点；正片相纸（Ilfochrome）是光面聚酯，没有。 */
        val lustre: Boolean = false,
        /** 乳剂边：片门四周的乳剂连续带宽度（像素，成片方向左/上/右/下）。 */
        val bandL: Int = 0,
        val bandT: Int = 0,
        val bandR: Int = 0,
        val bandB: Int = 0,
        /** 乳剂边的胶片本色（负片橙罩 / 反转片最大密度）；画在片门外的带上。 */
        val filmColor: Int = 0,
        /** 相夹手锉边的相纸最大密度色。 */
        val rebateColor: Int = Color.rgb(36, 25, 17),
    ) {
        val imgTop: Int get() = height - imgY - imgH
    }

    private fun load(ctx: Context) {
        if (metaLoaded) return
        synchronized(this) {
            if (metaLoaded) return
            val text = ctx.assets.open("fotufilm/frame_stocks.json").bufferedReader().use { it.readText() }
            meta = JSONObject(text).getJSONObject("stocks")
            metaLoaded = true
        }
    }

    private fun stockOf(ctx: Context, id: String): Stock {
        load(ctx)
        val root = meta
        val o = root?.optJSONObject(id) ?: root?.optJSONObject("portra400") ?: JSONObject()
        val notches = mutableListOf<Notch>()
        o.optJSONArray("sheetNotches")?.let { a ->
            for (i in 0 until a.length()) {
                val n = a.optJSONObject(i) ?: continue
                notches.add(Notch(n.optDouble("position", 0.0), n.optDouble("width", 0.1), n.optDouble("depth", 0.04)))
            }
        }
        val edges = mutableListOf<JSONObject>()
        o.optJSONArray("edgePrinting")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { edges.add(it) }
        }
        return Stock(
            name = o.optString("name", id),
            nativeFormat = o.optString("nativeFormat", "35mm"),
            reversal = o.optBoolean("reversal", false),
            monochrome = o.optBoolean("monochrome", false),
            baseRGB = rgbArray(o.optJSONArray("filmBase"), intArrayOf(203, 124, 62)),
            inkRGB = rgbArray(o.optJSONArray("filmInk"), intArrayOf(58, 23, 10)),
            posBaseRGB = rgbArray(o.optJSONArray("positiveBase"), intArrayOf(13, 13, 13)),
            posInkRGB = rgbArray(o.optJSONArray("positiveInk"), intArrayOf(238, 236, 228)),
            notches = notches,
            edges = edges,
        )
    }

    private fun rgbArray(a: org.json.JSONArray?, fallback: IntArray): IntArray {
        if (a == null || a.length() < 3) return fallback
        return IntArray(3) { i -> a.optInt(i, fallback[i]).coerceIn(0, 255) }
    }

    private fun rgb(v: IntArray): Int = Color.rgb(v[0], v[1], v[2])

    // ------------------------------------------------------------ format / geometry

    private fun canonFormat(id: String): String = when (id.lowercase()) {
        "135", "35mm", "135_half", "135_xpan" -> "35mm"
        "120", "120_6x6", "120-6x6", "120_645", "120_6x7", "120_6x8", "120_6x9" -> "120"
        "super35" -> "super35"
        "16mm", "super16" -> "16mm"
        "super8" -> "super8"
        "4x5" -> "4x5"
        "instaxmini", "instax-mini" -> "instaxmini"
        "instaxsquare", "instax-square" -> "instaxsquare"
        "instaxwide", "instax-wide" -> "instaxwide"
        else -> id.lowercase()
    }

    private fun isInstantFormat(id: String) = canonFormat(id).startsWith("instax")

    private fun geometry(id: String, motion: Boolean): Geom? = when (canonFormat(id)) {
        "35mm" -> {
            val pitch = if (motion) 4.74 else 4.75
            Geom(pitch * 8, 35.0, (pitch * 8 - 36) / 2, 5.5, 36.0, 24.0,
                if (motion) PERF_BH else PERF_KS, pitch, 2, true, false, false)
        }
        "super35" -> Geom(35.0, 18.96, 5.04, 0.145, 24.92, 18.67,
            PERF_BH, 4.74, 2, false, false, false)
        "16mm" -> Geom(16.0, 7.605, 2.85, 0.0925, 12.35, 7.42,
            PERF_16, 7.605, 1, false, false, false)
        "super8" -> Geom(7.976, 4.234, 1.59, 0.112, 5.79, 4.01,
            PERF_8, 4.234, 1, false, false, false)
        "120" -> Geom(61.0, 60.0, 2.5, 2.0, 56.0, 56.0, null, 0.0, 0, false, false, false)
        "4x5" -> Geom(100.0, 125.0, 2.5, 2.5, 95.0, 120.0, null, 0.0, 0, false, false, true)
        "instaxmini" -> Geom(54.0, 86.0, 4.0, 20.0, 46.0, 62.0, null, 0.0, 0, false, true, false)
        "instaxsquare" -> Geom(72.0, 86.0, 5.0, 19.0, 62.0, 62.0, null, 0.0, 0, false, true, false)
        "instaxwide" -> Geom(108.0, 86.0, 4.5, 19.5, 99.0, 62.0, null, 0.0, 0, false, true, false)
        else -> null
    }

    private fun sheetPreset(frame: String, m: Double): Sheet? = when (frame) {
        "paper-4x6" -> Sheet(152.4, 101.6, 3.0 * m, 0.0)
        "paper-5x7" -> Sheet(177.8, 127.0, 3.0 * m, 0.0)
        "paper-8x10" -> Sheet(254.0, 203.2, 3.0 * m, 0.0)
        "paper-5x5" -> Sheet(127.0, 127.0, 3.0 * m, 0.0)
        "carrier" -> Sheet(254.0, 203.2, 12.7 * m, 2.5)
        else -> null
    }

    private fun socialPreset(frame: String, m: Double): Social? = when (frame) {
        "social-square" -> Social(1.0, 1.0, 0.05 * m)
        "social-portrait" -> Social(4.0, 5.0, 0.05 * m)
        "social-story" -> Social(9.0, 16.0, 0.05 * m)
        else -> null
    }

    private fun mountPreset(fmt: String): Mount? = when (canonFormat(fmt)) {
        "35mm" -> Mount(50.8, 34.5, 23.0, 1.0)
        "120" -> Mount(70.0, 56.0, 56.0, 1.0)
        else -> null
    }

    /** 能承载相纸边框/片夹边的反射相纸介质（上游 `PrintPaper.isReflection`）。 */
    private fun isReflectionPaper(medium: String): Boolean = when (medium) {
        "crystal-archive", "ektacolor-edge", "endura-premier", "agfa-cp30",
        "ilfochrome-cps-1k", "ilfochrome-clm-1k" -> true
        else -> false
    }

    /** 正片相纸（Ilfochrome）：未曝光边留最大染料密度（深色边），表面光面没有绒面点。 */
    private fun isPositivePaper(medium: String): Boolean = medium.startsWith("ilfochrome")

    /** 相纸底色：各相纸的暖白略有差异；正片相纸的未曝光边是深色；非相纸介质用 0.91 线性中性卡纸。 */
    private fun paperColor(medium: String): Int = when {
        isPositivePaper(medium) -> Color.rgb(21, 18, 17)
        medium == "crystal-archive" -> Color.rgb(247, 245, 240)
        medium == "ektacolor-edge" -> Color.rgb(247, 244, 237)
        medium == "endura-premier" -> Color.rgb(248, 246, 241)
        medium == "agfa-cp30" -> Color.rgb(246, 243, 236)
        isReflectionPaper(medium) -> Color.rgb(246, 245, 241)
        else -> Color.rgb(245, 244, 240)
    }

    private fun isFilmFrame(frame: String) = frame == "film" || frame == "film-positive"

    /** 上游 `PrintFramePlacement.layout` 的通用材料落位：按片窗/相纸孔的形状决定是否随照片转向。 */
    private data class MatLay(val outW: Int, val outH: Int, val ix: Int, val iy: Int,
                              val scale: Double, val rotated: Boolean)

    private fun layoutMaterial(w: Int, h: Int, matW: Double, matH: Double,
                               apX: Double, apY: Double, apW: Double, apH: Double): MatLay {
        val rotated = apW != apH && (w > h) != (apW > apH)
        val scale = max(
            (if (rotated) h.toDouble() else w.toDouble()) / apW,
            (if (rotated) w.toDouble() else h.toDouble()) / apH,
        )
        val rawW = matW * scale
        val rawH = matH * scale
        val outW = ceil(if (rotated) rawH else rawW).toInt()
        val outH = ceil(if (rotated) rawW else rawH).toInt()
        val midX = apX + apW / 2
        val midY = apY + apH / 2
        val cx = if (rotated) rawH - midY * scale else midX * scale
        val cy = if (rotated) midX * scale else midY * scale
        val ix = Math.round(cx - w / 2.0).toInt()
        val iy = Math.round(cy - h / 2.0).toInt()
        return MatLay(outW, outH, ix, iy, scale, rotated)
    }

    /**
     * 乳剂边：从片门到第一处「不再是连续乳剂」的距离（mm，材料坐标 xLo/xHi/yLo/yHi）。
     * 与上游 `UnexposedEdge` 一致：到齿孔排内沿、片边，或下一格的一半；120/页片直接到片边。
     */
    private fun emulsionBands(g: Geom): DoubleArray {
        val acrossLen = if (g.horizontal) g.heightMM else g.widthMM
        val acrossAp0 = if (g.horizontal) g.ay else g.ax
        val acrossApLen = if (g.horizontal) g.ah else g.aw
        val alongLen = if (g.horizontal) g.widthMM else g.heightMM
        val alongAp0 = if (g.horizontal) g.ax else g.ay
        val alongApLen = if (g.horizontal) g.aw else g.ah
        val alongLo = alongAp0
        val alongHi = alongLen - (alongAp0 + alongApLen)
        var acrossLo = acrossAp0
        var acrossHi = acrossLen - (acrossAp0 + acrossApLen)
        val perf = g.perf
        if (perf != null && g.rows >= 1) {
            val innerLo = perf.edge + perf.w
            if (acrossAp0 > innerLo) acrossLo = min(acrossLo, acrossAp0 - innerLo)
            if (g.rows == 2) {
                val innerHi = acrossLen - perf.edge - perf.w
                if (innerHi > acrossAp0 + acrossApLen) {
                    acrossHi = min(acrossHi, innerHi - (acrossAp0 + acrossApLen))
                }
            }
        }
        return if (g.horizontal) doubleArrayOf(alongLo, alongHi, acrossLo, acrossHi)
        else doubleArrayOf(acrossLo, acrossHi, alongLo, alongHi)
    }

    // ------------------------------------------------------------ printing data

    private fun edgeFor(stock: Stock, fmt: String): JSONObject? =
        stock.edges.firstOrNull { it.optString("format") == fmt }

    private fun numberedMarks(stock: Stock, fmt: String, frameNo: Int): List<Mark> {
        val e = edgeFor(stock, fmt) ?: return emptyList()
        val arr = e.optJSONArray("marks") ?: return emptyList()
        val out = mutableListOf<Mark>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val raw = m.optString("text")
            val text = when (raw) {
                "1" -> frameNo.toString()
                "1A" -> "${frameNo}A"
                else -> raw
            }
            val w = if (raw == "1" || raw == "1A")
                m.optDouble("w", 1.0) * text.length.toDouble() / raw.length.toDouble()
            else m.optDouble("w", 1.0)
            out.add(Mark(text, m.optDouble("x", 0.0), m.optDouble("y", 0.0), w, m.optDouble("h", 1.2)))
        }
        return out
    }

    /** `FilmEdgePrinting.run`: 连动 frames 格，每格厂印沿传输偏移 pitch 并各自编号。 */
    private fun runMarks(stock: Stock, fmt: String, frameNo: Int, frames: Int, pitch: Double): List<Mark> {
        val out = mutableListOf<Mark>()
        for (index in 0 until max(frames, 1)) {
            val shift = index * pitch
            for (m in numberedMarks(stock, fmt, frameNo + index)) {
                out.add(m.copy(x = m.x + shift))
            }
        }
        return out
    }

    /** `FilmEdgePrinting.barcodeRun`: 每格按自身格号出 DX 码，再沿传输偏移。 */
    private fun barcodeBars(stock: Stock, fmt: String, frameNo: Int, frames: Int, pitch: Double): List<Bar> {
        if (fmt != "35mm") return emptyList()
        val e = edgeFor(stock, "35mm") ?: return emptyList()
        val dx = e.optJSONObject("dx") ?: return emptyList()
        val p1 = dx.optInt("p1", 0)
        val p2 = dx.optInt("p2", 0)
        val out = mutableListOf<Bar>()
        for (index in 0 until max(frames, 1)) {
            val n = frameNo + index
            val shift = index * pitch
            val marks = numberedMarks(stock, "35mm", n)
            for (b in barcodeOne(marks, p1, p2, n)) {
                out.add(b.copy(x = b.x + shift))
            }
        }
        return out
    }

    private fun barcodeOne(marks: List<Mark>, p1: Int, p2: Int, frame: Int): List<Bar> {
        // 下片轨：在时钟轨上界以下的厂印（片边数字）。
        val rail = marks.filter { it.y < 1.80 }
        val out = mutableListOf<Bar>()
        for ((start, half) in listOf(10.2 to false, 29.7 to true)) {
            val prior = rail.filter { it.x < start }.maxByOrNull { it.x }
            val after = if (prior != null) max(start, prior.x + prior.w + 0.25) else start
            out.addAll(dxBars(p1, p2, frame, half, after))
        }
        return out
    }

    private fun dxBars(p1: Int, p2: Int, frame: Int, half: Boolean, start: Double): List<Bar> {
        fun bits(v: Int, n: Int) = (0 until n).map { ((v shr (n - 1 - it)) and 1) == 1 }
        val first = bits(p1, 7)
        val second = bits(p2, 4)
        val count = bits(frame and 63, 6)
        val parity = (first + second + count + listOf(half)).count { it } % 2 == 1
        val data = mutableListOf(true, false, true, false, true, false)
        data.addAll(first)
        data.add(false)
        data.addAll(second)
        data.addAll(count)
        data.addAll(listOf(half, false, parity, false, true, false, true))
        val clock = "1111101010101010101010101010111".map { it == '1' }
        val cell = 0.381
        val out = mutableListOf<Bar>()
        fun runs(cells: List<Boolean>, lo: Double, hi: Double) {
            var i = 0
            while (i < cells.size) {
                if (!cells[i]) { i++; continue }
                val s = i
                while (i < cells.size && cells[i]) i++
                out.add(Bar(start + s * cell, lo, (i - s) * cell, hi - lo))
            }
        }
        runs(data, 0.25, 0.76)
        runs(clock, 1.30, 1.80)
        return out
    }

    // ------------------------------------------------------------ layout

    private fun cropFor(w: Int, h: Int, geo: Geom, cfg: FotufilmCfg): Rect? {
        val across = geo.aw
        val down = geo.ah
        val rotated = across != down && (w > h) != (across > down)
        val aspect = if (rotated) down / across else across / down
        var cw = w
        var ch = h
        if (w.toDouble() / h > aspect) {
            cw = min(w, max(1, (h * aspect).roundToInt()))
        } else {
            ch = min(h, max(1, (w / aspect).roundToInt()))
        }
        if (w - cw <= 1 && h - ch <= 1) return null
        val fx = cfg.pfFx.coerceIn(-1f, 1f).toDouble()
        val fy = cfg.pfFy.coerceIn(-1f, 1f).toDouble()
        val x = ((w - cw) * (fx + 1) / 2).roundToInt().coerceIn(0, w - cw)
        val y = ((h - ch) * (fy + 1) / 2).roundToInt().coerceIn(0, h - ch)
        return Rect(x, y, x + cw, y + ch)
    }

    private fun planOf(w: Int, h: Int, cfg: FotufilmCfg, stock: Stock): Plan? {
        val frame = cfg.printFrame
        val mul = cfg.pfMargin.coerceIn(0f, 3f).toDouble()

        // 1) 社交画布：固定画幅，不旋转，照片完整放入（不裁切）。
        socialPreset(frame, mul)?.let { social ->
            val aspect = social.aspectW / social.aspectH
            val margin = (social.margin * min(1.0, aspect)).coerceAtMost(0.45)
            val ch = max(w / (aspect - 2 * margin), h / (1 - 2 * margin))
            val cw = ceil(ch * aspect).toInt()
            val chi = ceil(ch).toInt()
            return Plan(frame, cw, chi, ((cw - w) / 2.0).roundToInt(), ((chi - h) / 2.0).roundToInt(),
                w, h, 1.0, false, null, null, social, null,
                Color.rgb(255, 255, 255), Color.rgb(255, 255, 255), Color.BLACK,
                emptyList(), emptyList(), null)
        }

        // 2) 白/黑留白：跟随画面的卡纸（上游宽度为短边的 8% × margin；无材料层）。
        if (frame == "white-mount" || frame == "black-mount") {
            val short = min(w, h) * mul
            val horiz = ceil(short * 0.08).toInt()
            val vert = ceil(short * 0.08).toInt()
            val color = if (frame == "black-mount") Color.rgb(39, 39, 39) else paperColor(cfg.mediumId)
            return Plan(frame, w + 2 * horiz, h + 2 * vert, horiz, vert, w, h, 1.0, false,
                null, null, null, null, color, color, rgb(stock.inkRGB),
                emptyList(), emptyList(), null)
        }

        // 2b) 乳剂边：照片外一圈是真实显影出来的未曝光胶片（片门到齿孔内沿/片边的真实宽度），
        //     再外面是相纸留白（上游 Emulsion Border：负片橙罩 / 反转片最大密度 / 正片相纸深色边）。
        if (frame == "emulsion") {
            val fmt = canonFormat(cfg.printFrameGate.ifEmpty { stock.nativeFormat })
            if (isInstantFormat(fmt) || isInstantFormat(stock.nativeFormat)) return null
            val motion = canonFormat(stock.nativeFormat) in setOf("super35", "16mm", "super8")
            val g = geometry(fmt, motion) ?: return null
            val b = emulsionBands(g)
            val rotated = g.aw != g.ah && (w > h) != (g.aw > g.ah)
            val scale = max(
                (if (rotated) h.toDouble() else w.toDouble()) / g.aw,
                (if (rotated) w.toDouble() else h.toDouble()) / g.ah,
            )
            val bL = ceil((if (rotated) b[3] else b[0]) * scale).toInt().coerceAtLeast(1)
            val bR = ceil((if (rotated) b[2] else b[1]) * scale).toInt().coerceAtLeast(1)
            val bT = ceil((if (rotated) b[1] else b[3]) * scale).toInt().coerceAtLeast(1)
            val bB = ceil((if (rotated) b[0] else b[2]) * scale).toInt().coerceAtLeast(1)
            val short = min(w, h) * mul
            val horiz = ceil(short * 0.07).toInt()
            val vert = ceil(short * 0.11).toInt()
            val outW = w + bL + bR + 2 * horiz
            val outH = h + bT + bB + 2 * vert
            val paper = paperColor(cfg.mediumId)
            val filmBase = rgb(stock.baseRGB)
            return Plan(frame, outW, outH, horiz + bL, vert + bT, w, h, 1.0, false,
                null, null, null, null, paper, Color.rgb(245, 244, 240),
                rgb(stock.inkRGB), emptyList(), emptyList(), null,
                bandL = bL, bandT = bT, bandR = bR, bandB = bB,
                filmColor = filmBase, rebateColor = Color.rgb(36, 25, 17))
        }

        // 3) 相纸 / 片夹边：按英寸裁切尺寸与留白（easel margin + rebate），随照片方向转向。
        sheetPreset(frame, mul)?.let { sh ->
            // 相纸/片夹边只存在于反射相纸上（屏幕/负片/电影印片等介质不印纸）。
            if (!isReflectionPaper(cfg.mediumId)) return null
            val positive = isPositivePaper(cfg.mediumId)
            if (frame == "carrier" && (positive || stock.reversal || isInstantFormat(stock.nativeFormat))) return null
            val inset = sh.marginMM + sh.rebateMM
            val lay = layoutMaterial(w, h, sh.widthMM, sh.heightMM,
                inset, inset, sh.widthMM - 2 * inset, sh.heightMM - 2 * inset)
            val paper = paperColor(cfg.mediumId)
            return Plan(frame, lay.outW, lay.outH, lay.ix, lay.iy, w, h, lay.scale, lay.rotated,
                null, sh, null, null, paper, Color.rgb(245, 244, 240), rgb(stock.inkRGB),
                emptyList(), emptyList(), null,
                lustre = !positive, rebateColor = Color.rgb(36, 25, 17))
        }

        // 4) 幻灯卡纸：2×2 in / 70 mm 卡纸，孔为圆角矩形（reversal 胶片才可用，随照片转向）。
        if (frame == "slide-mount") {
            if (!stock.reversal || isInstantFormat(stock.nativeFormat)) return null
            val mount = mountPreset(cfg.printFrameGate.ifEmpty { stock.nativeFormat }) ?: return null
            val apX = (mount.mountMM - mount.aw) / 2
            val apY = (mount.mountMM - mount.ah) / 2
            val lay = layoutMaterial(w, h, mount.mountMM, mount.mountMM, apX, apY, mount.aw, mount.ah)
            return Plan(frame, lay.outW, lay.outH, lay.ix, lay.iy, w, h, lay.scale, lay.rotated,
                null, null, null, mount, rgb(stock.baseRGB), Color.rgb(239, 239, 238),
                rgb(stock.inkRGB), emptyList(), emptyList(), null)
        }

        // 5) 胶片边 / 正像胶片边。
        if (isFilmFrame(frame)) {
            val stockInstant = isInstantFormat(stock.nativeFormat)
            if (frame == "film-positive" && (stock.reversal || stockInstant)) return null
            val fmt = canonFormat(cfg.printFrameGate.ifEmpty { stock.nativeFormat })
            val gateInstant = isInstantFormat(fmt)
            if (stockInstant != gateInstant) return null
            if (stockInstant && canonFormat(stock.nativeFormat) != fmt) return null
            // 电影片库（Vision3 等）用 BH 齿孔；静片 35mm 用 KS。
            val motion = canonFormat(stock.nativeFormat) in setOf("super35", "16mm", "super8")
            var geo = geometry(fmt, motion) ?: return null
            geo = geo.spanning(cfg.pfFrames.toInt())
            if (cfg.pfCamera == "mediumFormatBack") geo = geo.exposingEdges()

            val crop = cropFor(w, h, geo, cfg)
            val sw = crop?.width() ?: w
            val sh = crop?.height() ?: h
            val lay = layoutMaterial(sw, sh, geo.widthMM, geo.heightMM, geo.ax, geo.ay, geo.aw, geo.ah)
            val frameNo = cfg.pfFrameNo.toInt().coerceIn(0, 38)
            // 连动格距是一片走一格的长度（135 为 38 mm、120 为 60 mm），不是齿孔距。
            val rollPitch = (if (geo.horizontal) geo.widthMM else geo.heightMM) / max(geo.frames, 1)
            val marks = if (cfg.edgeText)
                runMarks(stock, fmt, frameNo, geo.frames, rollPitch) else emptyList()
            val bars = if (cfg.edgeText && !stock.reversal)
                barcodeBars(stock, fmt, frameNo, geo.frames, rollPitch) else emptyList()
            val pos = frame == "film-positive"
            val baseColor = when {
                pos -> rgb(stock.posBaseRGB)
                stockInstant -> Color.rgb(248, 247, 244)
                else -> rgb(stock.baseRGB)
            }
            // 扫描床 0.96 线性 → sRGB ≈ 250；倒扫（正像）孔是黑场 0。
            val cutColor = if (pos) Color.BLACK else Color.rgb(250, 250, 249)
            val ink = if (pos) rgb(stock.posInkRGB) else rgb(stock.inkRGB)
            return Plan(frame, lay.outW, lay.outH, lay.ix, lay.iy, sw, sh, lay.scale, lay.rotated,
                geo, null, null, null, baseColor, cutColor, ink, marks, bars, crop,
                instant = stockInstant)
        }

        return null
    }

    // ------------------------------------------------------------ compose

    /**
     * 16 位合成用的落位（r171.9.57）：照片以 1:1（必要时先按 crop 裁切）画在成片的
     * (imgX, imgTop)，与 [compose] 的落位一致。`outW/outH` 是成片尺寸（边框会外扩）。
     */
    class Place(val outW: Int, val outH: Int, val imgX: Int, val imgTop: Int,
                val imgW: Int, val imgH: Int, val crop: Rect?)

    fun placeOf(ctx: Context, w: Int, h: Int, cfg: FotufilmCfg): Place {
        val id = Place(w, h, 0, 0, w, h, null)
        if (cfg.printFrame == "none" || cfg.rebateOn) return id
        val stock = stockOf(ctx, cfg.filmId)
        val p = planOf(w, h, cfg, stock) ?: return id
        return Place(p.width, p.height, p.imgX, p.imgTop, p.imgW, p.imgH, p.crop)
    }

    fun compose(ctx: Context, src: Bitmap, cfg: FotufilmCfg): Bitmap {
        if (cfg.printFrame == "none" || cfg.rebateOn) return src
        val stock = stockOf(ctx, cfg.filmId)
        val plan = planOf(src.width, src.height, cfg, stock) ?: return src
        if (plan.width <= 0 || plan.height <= 0) return src
        val out = Bitmap.createBitmap(plan.width, plan.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)

        if (plan.frame == "slide-mount") {
            drawSlideMount(c, plan, src)
            return out
        }

        val photo = plan.crop?.let { r ->
            Bitmap.createBitmap(src, r.left, r.top, r.width(), r.height())
        } ?: src
        val top = plan.imgTop
        val holeRect = RectF(plan.imgX.toFloat(), top.toFloat(),
            (plan.imgX + plan.imgW).toFloat(), (top + plan.imgH).toFloat())
        val full = RectF(0f, 0f, plan.width.toFloat(), plan.height.toFloat())

        when {
            isFilmFrame(plan.frame) && plan.geo != null -> {
                if (plan.instant) {
                    // 一次成像：一体式相纸框是干净的 0.94 线性白框（上游 baseRGB 0.94），
                    // 不是显影片基 —— 不铺片基纹理/颗粒/溢光。
                    c.drawColor(plan.baseColor)
                    c.drawBitmap(photo, plan.imgX.toFloat(), top.toFloat(), null)
                } else {
                    // 整条底片与照片连续显影：
                    //  ① 片基带乳剂密度起伏，照片盖住片门；
                    //  ② 光晕从片门溢出到片边，颗粒用同一张无缝 tile 连续铺过片门边；
                    //  ③ 孔、厂印、DX 码最后画。
                    drawDevelopedBase(c, plan)
                    c.drawBitmap(photo, plan.imgX.toFloat(), top.toFloat(), null)
                    drawEdgeBleed(c, plan, photo, 1f)
                    drawGrain(c, full, holeRect, if (plan.frame == "film-positive") 0.36f else 0.50f)
                    drawGrainContinuous(c, holeRect, if (plan.frame == "film-positive") 0.05f else 0.06f)
                    drawFilm(c, plan, stock)
                }
            }
            plan.frame == "emulsion" -> {
                // 相纸留白 → 显影出来的乳剂带（手锉边 + 片基纹理 + 片门溢光）→ 照片 → 连续细颗粒。
                c.drawColor(plan.baseColor)
                drawEmulsionBand(c, plan, stock)
                drawEdgeBleed(c, plan, photo, 1f)
                c.drawBitmap(photo, plan.imgX.toFloat(), top.toFloat(), null)
                drawGrainContinuous(c, holeRect, 0.055f)
            }
            plan.frame == "carrier" -> {
                // 相纸 → RC 绒面微点（不含照片与片夹黑边）→ 手锉片夹边 → 照片。
                c.drawColor(plan.baseColor)
                val rebate = ((plan.sheet?.rebateMM ?: 0.0) * plan.scale).toFloat()
                if (plan.lustre) {
                    drawLustre(c, plan.scale, full, RectF(holeRect.left - rebate, holeRect.top - rebate,
                        holeRect.right + rebate, holeRect.bottom + rebate))
                }
                drawCarrier(c, plan)
                c.drawBitmap(photo, plan.imgX.toFloat(), top.toFloat(), null)
            }
            plan.sheet != null -> {
                // 相纸印相：相纸底色（正片相纸是深色边）→ 绒面微点只在留白 → 照片。
                c.drawColor(plan.baseColor)
                if (plan.lustre) drawLustre(c, plan.scale, full, holeRect)
                c.drawBitmap(photo, plan.imgX.toFloat(), top.toFloat(), null)
            }
            else -> {
                // 留白 / 社交画布：纯底色 + 照片（上游本就是干净留白，无材料纹理）。
                c.drawColor(plan.baseColor)
                c.drawBitmap(photo, plan.imgX.toFloat(), top.toFloat(), null)
            }
        }

        if (photo !== src) photo.recycle()
        return out
    }

    private fun drawSlideMount(c: Canvas, plan: Plan, src: Bitmap) {
        val m = plan.mount ?: return
        c.drawColor(plan.cutoutColor) // 卡纸色（0.86 线性 ≈ 239）
        // 孔随照片方向转向（35mm 片窗 34.5×23 遇竖片变成 23×34.5）。
        val aw = if (plan.rotated) m.ah else m.aw
        val ah = if (plan.rotated) m.aw else m.ah
        val left = ((m.mountMM - aw) / 2 * plan.scale).toFloat()
        val t = ((m.mountMM - ah) / 2 * plan.scale).toFloat()
        val win = RectF(left, t, left + (aw * plan.scale).toFloat(), t + (ah * plan.scale).toFloat())
        val r = (m.radiusMM * plan.scale).toFloat()
        val clip = Path().apply { addRoundRect(win, r, r, Path.Direction.CW) }
        // 片窗内先铺反转片最大密度：照片比片窗瘦时，露出的就是这圈深色片基。
        c.drawRoundRect(win, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = plan.baseColor })
        // 卡纸有厚度：片窗上沿与左沿各 0.35 mm 内阴影（照片随后盖住中间，只留在片基露出的边上）。
        val shw = (0.35 * plan.scale).toFloat()
        val sh = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 0, 0, 0) }
        c.save()
        c.clipPath(clip)
        c.drawRect(win.left, win.top, win.right, win.top + shw, sh)
        c.drawRect(win.left, win.top, win.left + shw, win.bottom, sh)
        // 照片按整数像素落位；圆角由片窗裁出。
        c.drawBitmap(src, plan.imgX.toFloat(), plan.imgTop.toFloat(), null)
        c.restore()
    }

    /** 片夹手锉外边：围绕照片外扩 rebate 的抖动轮廓（0.5 mm 步长的值噪声），整块填相纸最大密度色。 */
    private fun drawCarrier(c: Canvas, plan: Plan) {
        val sh = plan.sheet ?: return
        val rebate = (sh.rebateMM * plan.scale).toFloat()
        if (rebate <= 0f) return
        val top = plan.imgTop.toFloat()
        val left = plan.imgX - rebate
        val right = plan.imgX + plan.imgW + rebate
        val tt = top - rebate
        val bb = top + plan.imgH + rebate
        val path = Path()
        val s = plan.scale.toFloat().coerceAtLeast(0.01f)
        val maxAmp = 0.25f * sh.rebateMM.toFloat()
        val corners = arrayOf(
            floatArrayOf(left, tt), floatArrayOf(right, tt),
            floatArrayOf(right, bb), floatArrayOf(left, bb),
        )
        val normals = arrayOf(floatArrayOf(0f, -1f), floatArrayOf(1f, 0f),
            floatArrayOf(0f, 1f), floatArrayOf(-1f, 0f))
        for (side in 0..3) {
            val from = corners[side]
            val to = corners[(side + 1) % 4]
            val lenPx = hypot(to[0] - from[0], to[1] - from[1])
            val count = max(2, ceil(lenPx / (0.5f * s)).toInt())
            for (i in 0..count) {
                val t = i / count.toFloat()
                val alongMm = lenPx * t / s
                val wobble = filingNoise(alongMm * 0.35f, side * 7.3f, 409) +
                    0.4f * filingNoise(alongMm * 1.6f, side * 3.1f, 613)
                val amount = (wobble * 0.22f).coerceIn(-maxAmp, maxAmp) * s
                val px = from[0] + (to[0] - from[0]) * t + normals[side][0] * amount
                val py = from[1] + (to[1] - from[1]) * t + normals[side][1] * amount
                if (side == 0 && i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
        }
        path.close()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = plan.rebateColor
        }
        c.drawPath(path, paint)
    }

    /** 上游 `filingNoise`：约 -1…1 的平滑值噪声，用于手锉片夹/乳剂带外沿。 */
    private fun filingNoise(x: Float, y: Float, seed: Int): Float {
        val ix = kotlin.math.floor(x).toInt()
        val iy = kotlin.math.floor(y).toInt()
        val fx = x - ix
        val fy = y - iy
        val u = fx * fx * (3 - 2 * fx)
        val v = fy * fy * (3 - 2 * fy)
        fun sample(a: Int, b: Int): Float {
            var n = (a.toUInt() * 374761393u) + (b.toUInt() * 668265263u) + (seed.toUInt() * 1013904223u)
            n = (n xor (n shr 13)) * 1274126177u
            n = n xor (n shr 16)
            return (n and 0xFFFFu).toFloat() / 32767.5f - 1f
        }
        val a = sample(ix, iy)
        val b = sample(ix + 1, iy)
        val cc = sample(ix, iy + 1)
        val d = sample(ix + 1, iy + 1)
        return (a + (b - a) * u) * (1 - v) + (cc + (d - cc) * u) * v
    }

    /**
     * 乳剂边：照片四周是一圈显影过的未曝光胶片，宽度由片门几何决定（到齿孔内沿/片边/半格），
     * 外沿是手锉片夹的轻微起伏；片基带密度起伏、细颗粒，再由 [drawEdgeBleed] 把片门光晕溢进来。
     */
    private fun drawEmulsionBand(c: Canvas, plan: Plan, stock: Stock) {
        val outer = RectF(
            (plan.imgX - plan.bandL).toFloat(), (plan.imgTop - plan.bandT).toFloat(),
            (plan.imgX + plan.imgW + plan.bandR).toFloat(), (plan.imgTop + plan.imgH + plan.bandB).toFloat(),
        )
        val minBand = min(min(plan.bandL, plan.bandR), min(plan.bandT, plan.bandB)).toFloat().coerceAtLeast(1f)
        val maxAmp = min(minBand * 0.25f, max(1.2f, minBand * 0.6f))
        val path = Path()
        val corners = arrayOf(
            floatArrayOf(outer.left, outer.top), floatArrayOf(outer.right, outer.top),
            floatArrayOf(outer.right, outer.bottom), floatArrayOf(outer.left, outer.bottom),
        )
        val normals = arrayOf(floatArrayOf(0f, -1f), floatArrayOf(1f, 0f),
            floatArrayOf(0f, 1f), floatArrayOf(-1f, 0f))
        for (side in 0..3) {
            val from = corners[side]
            val to = corners[(side + 1) % 4]
            val len = hypot(to[0] - from[0], to[1] - from[1])
            val count = max(2, ceil(len / max(1f, minBand * 0.5f)).toInt())
            for (i in 0..count) {
                val u = i / count.toFloat()
                val along = len * u
                val wob = filingNoise(along * 0.22f, side * 5.1f, 733) +
                    0.5f * filingNoise(along * 1.1f, side * 2.7f, 911)
                val amt = (wob * maxAmp * 0.55f).coerceIn(-maxAmp, maxAmp)
                val px = from[0] + (to[0] - from[0]) * u + normals[side][0] * amt
                val py = from[1] + (to[1] - from[1]) * u + normals[side][1] * amt
                if (side == 0 && i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
        }
        path.close()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = BitmapShader(developedBaseTile(plan.filmColor), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val gp = Paint(Paint.ANTI_ALIAS_FLAG)
        gp.shader = BitmapShader(grainTile(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        gp.alpha = ((if (stock.reversal) 0.34f else 0.48f) * 255).toInt().coerceIn(0, 255)
        c.save()
        c.clipPath(path)
        c.drawRect(outer, p)
        c.drawRect(outer, gp)
        c.restore()
    }

    // ------------------------------------------------------------ film strip

    private fun drawFilm(c: Canvas, plan: Plan, stock: Stock) {
        val g = plan.geo ?: return
        val s = plan.scale.toFloat()
        // 与上游 Web 渲染器同一套变换：原点左下、y 向上；rotated 时整片旋转。
        c.save()
        c.translate(0f, plan.height.toFloat())
        c.scale(s, -s)
        if (plan.rotated) {
            c.translate(g.heightMM.toFloat(), 0f)
            c.rotate(90f)
        }
        c.clipRect(0f, 0f, g.widthMM.toFloat(), g.heightMM.toFloat())

        // ---- 厂印与 DX 码：参考条坐标 x 沿传输、y 横向（原点左下）。
        if (plan.marks.isNotEmpty() || plan.bars.isNotEmpty()) {
            c.save()
            if (!g.horizontal) {
                // 竖向传输：参考条 x 沿片长向下 = 材料 y 向上，整组随片旋转。
                c.translate(g.widthMM.toFloat(), 0f)
                c.rotate(90f)
            }
            val along = if (g.horizontal) g.widthMM else g.heightMM
            val across = if (g.horizontal) g.heightMM else g.widthMM
            c.clipRect(0f, 0f, along.toFloat(), across.toFloat())

            if (plan.marks.isNotEmpty()) {
                val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = plan.inkColor
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                }
                val bounds = Rect()
                for (m in plan.marks) {
                    if (m.text.isEmpty() || m.w <= 0 || m.h <= 0) continue
                    ink.textSize = 100f
                    ink.getTextBounds(m.text, 0, m.text.length, bounds)
                    val tw = bounds.width().toFloat()
                    val th = bounds.height().toFloat()
                    if (tw <= 0f || th <= 0f) continue
                    c.save()
                    // 参考条里字是正立的（y 向上）：盒左下角 (x,y)，字盒占 [y, y+h]。
                    c.translate(m.x.toFloat(), (m.y + m.h).toFloat())
                    c.scale(m.w.toFloat() / tw, -m.h.toFloat() / th)
                    c.drawText(m.text, -bounds.left.toFloat(), -bounds.top.toFloat(), ink)
                    c.restore()
                }
            }
            if (plan.bars.isNotEmpty()) {
                val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = plan.inkColor
                    alpha = 232
                }
                for (b in plan.bars) {
                    c.drawRect(b.x.toFloat(), b.y.toFloat(),
                        (b.x + b.w).toFloat(), (b.y + b.h).toFloat(), barPaint)
                }
            }
            c.restore()
        }

        // ---- 齿孔：底片孔是扫描床白，倒扫（正像）孔是黑。
        val perf = g.perf
        if (perf != null && g.pitchMM > 0) {
            c.save()
            if (g.horizontal) {
                // 横向传输：槽位坐标 (横跨 = x, 沿传输 = y) 转到材料坐标。
                c.translate(0f, g.heightMM.toFloat())
                c.rotate(-90f)
            }
            val across = if (g.horizontal) g.heightMM else g.widthMM
            val along = if (g.horizontal) g.widthMM else g.heightMM
            c.clipRect(0f, 0f, across.toFloat(), along.toFloat())
            val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = plan.cutoutColor
            }
            val rows = if (g.rows == 2) listOf(perf.edge, across - perf.edge - perf.w) else listOf(perf.edge)
            // 16 mm 孔对齐画幅线（first=0），Super 8 对齐画幅中心（pitch/2）。
            var centre = if (perf === PERF_16) 0.0 else g.pitchMM / 2
            while (centre <= along + 1e-6) {
                for (row in rows) {
                    if (perf.bell) {
                        val p = Path()
                        addBell(p, row + perf.w / 2, centre, perf.w, perf.h)
                        c.drawPath(p, cut)
                    } else {
                        val rr = min(perf.radius, min(perf.w, perf.h) / 2).toFloat()
                        val rect = RectF(row.toFloat(), (centre - perf.h / 2).toFloat(),
                            (row + perf.w).toFloat(), (centre + perf.h / 2).toFloat())
                        c.drawRoundRect(rect, rr, rr, cut)
                    }
                }
                centre += g.pitchMM
            }
            c.restore()
        }

        // ---- 页片缺口码（4×5）：贴右上边，椭圆以片顶为心、越出部分被裁掉形成咬缺。
        if (g.sheet && stock.notches.isNotEmpty()) {
            val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = plan.cutoutColor
            }
            for (n in stock.notches) {
                val l = g.widthMM - 30.0 + n.position * 20.0
                val b = g.heightMM - n.depth * 20.0
                c.drawOval(RectF(l.toFloat(), b.toFloat(),
                    (l + n.width * 20.0).toFloat(), (b + n.depth * 40.0).toFloat()), cut)
            }
        }
        c.restore()
    }

    /** Bell & Howell 齿孔：两平行边 + 两半圆（与上游 perforationOutline 同形）。 */
    private fun addBell(path: Path, cx: Double, cy: Double, w: Double, h: Double) {
        val r = w / 2
        val half = h / 2
        val flat = kotlin.math.asin(min(1.0, half / r))
        val run = r * cos(flat)
        val pts = ArrayList<Pair<Double, Double>>(220)
        fun line(ax: Double, ay: Double, bx: Double, by: Double) {
            val len = hypot(bx - ax, by - ay)
            val steps = max(1, ceil(len / 0.04).toInt())
            for (i in 0 until steps) {
                val t = i.toDouble() / steps
                pts.add((ax + (bx - ax) * t) to (ay + (by - ay) * t))
            }
        }
        fun arc(a0: Double, a1: Double) {
            val len = r * abs(a1 - a0)
            val steps = max(1, ceil(len / 0.04).toInt())
            for (i in 0 until steps) {
                val t = i.toDouble() / steps
                val a = a0 + (a1 - a0) * t
                pts.add((cx + cos(a) * r) to (cy + sin(a) * r))
            }
        }
        line(cx - run, cy - half, cx + run, cy - half)
        arc(-flat, flat)
        line(cx + run, cy + half, cx - run, cy + half)
        arc(Math.PI - flat, Math.PI + flat)
        if (pts.isEmpty()) return
        path.moveTo(pts[0].first.toFloat(), pts[0].second.toFloat())
        for (i in 1 until pts.size) path.lineTo(pts[i].first.toFloat(), pts[i].second.toFloat())
        path.close()
    }

    // ------------------------------------------------------------ continuous development

    private val baseTiles = HashMap<Int, Bitmap>()

    /**
     * 片基的连续乳剂密度起伏（Developed strip）：低频率团块 + 微颗粒，随 baseColor 缓存。
     * 值是确定性种子噪声，保证同一次导出与预览看到同一张片基；片门内被照片盖住，
     * 只在片边/rebate 露出，所以看起来不是一块均匀色块。
     */
    private fun developedBaseTile(base: Int): Bitmap = synchronized(baseTiles) {
        baseTiles.getOrPut(base) {
            val sz = 224
            val grid = 28
            val rnd = java.util.Random(0x5EED2026L)
            val g = FloatArray((grid + 1) * (grid + 1)) { (rnd.nextFloat() - 0.5f) * 2f }
            val br = (base ushr 16) and 0xFF
            val bg = (base ushr 8) and 0xFF
            val bb = base and 0xFF
            val px = IntArray(sz * sz)
            val step = sz.toFloat() / grid
            for (y in 0 until sz) {
                val fy = y / step
                val iy = fy.toInt().coerceIn(0, grid - 1)
                val ty = fy - iy
                val ty2 = ty * ty * (3f - 2f * ty)
                for (x in 0 until sz) {
                    val fx = x / step
                    val ix = fx.toInt().coerceIn(0, grid - 1)
                    val tx = fx - ix
                    val tx2 = tx * tx * (3f - 2f * tx)
                    val a = g[iy * (grid + 1) + ix]
                    val b = g[iy * (grid + 1) + ix + 1]
                    val cc = g[(iy + 1) * (grid + 1) + ix]
                    val d = g[(iy + 1) * (grid + 1) + ix + 1]
                    val lo = a + (b - a) * tx2
                    val hi = cc + (d - cc) * tx2
                    var v = lo + (hi - lo) * ty2
                    // 细粒
                    v += (rnd.nextFloat() - 0.5f) * 0.12f
                    fun ch(c: Int): Int = (c + v * max(3.0, c * 0.11)).roundToInt().coerceIn(0, 255)
                    px[y * sz + x] = Color.argb(255, ch(br), ch(bg), ch(bb))
                }
            }
            val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
            bmp.setPixels(px, 0, sz, 0, 0, sz, sz)
            bmp
        }
    }

    private fun drawDevelopedBase(c: Canvas, plan: Plan) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = BitmapShader(developedBaseTile(plan.baseColor), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        c.drawRect(0f, 0f, plan.width.toFloat(), plan.height.toFloat(), p)
    }

    /**
     * 片门边溢光：用照片四条边的平均色，向片门外羽化一条窄带（带色相不改画质），
     * 模拟高光在乳剂/片基里的横向扩散——片门与片边因此不是硬切。
     * 乳剂边场景只溢进乳剂带（不越过手锉外沿），片边场景溢进片基/孔带。
     */
    private fun drawEdgeBleed(c: Canvas, plan: Plan, photo: Bitmap, strength: Float) {
        if (photo.width < 4 || photo.height < 4) return
        val bleed = max(3f, minOf(plan.imgW, plan.imgH) * 0.018f)
        val alpha = ((if (plan.frame == "film-positive") 30 else 44) * strength)
            .toInt().coerceIn(0, 255)
        if (alpha <= 0) return
        fun avgEdge(vertical: Boolean, atStart: Boolean): Int {
            val pw = photo.width
            val ph = photo.height
            val row = IntArray(pw)
            var r = 0L; var g = 0L; var b = 0L; var n = 0
            val depth = max(1, min(pw, ph) / 90)
            if (!vertical) {
                val y0 = if (atStart) 0 else ph - depth
                for (yy in y0 until y0 + depth) {
                    photo.getPixels(row, 0, pw, 0, yy, pw, 1)
                    for (x in 0 until pw step max(1, pw / 120)) {
                        val p = row[x]; r += (p ushr 16) and 0xFF; g += (p ushr 8) and 0xFF; b += p and 0xFF; n++
                    }
                }
            } else {
                val x0 = if (atStart) 0 else pw - depth
                for (xx in x0 until x0 + depth) {
                    for (y in 0 until ph step max(1, ph / 120)) {
                        val p = photo.getPixel(xx, y); r += (p ushr 16) and 0xFF; g += (p ushr 8) and 0xFF; b += p and 0xFF; n++
                    }
                }
            }
            if (n == 0) return Color.TRANSPARENT
            return Color.argb(alpha, (r / n).toInt(), (g / n).toInt(), (b / n).toInt())
        }
        val left = plan.imgX.toFloat(); val top = plan.imgTop.toFloat()
        val right = left + plan.imgW; val bottom = top + plan.imgH
        val transparent = Color.argb(0, 0, 0, 0)
        val pt = Paint(Paint.ANTI_ALIAS_FLAG)
        val cTop = avgEdge(false, true); val cBottom = avgEdge(false, false)
        val cLeft = avgEdge(true, true); val cRight = avgEdge(true, false)
        // 乳剂边：溢光只落在显影带内（片门到齿孔/片边之间的乳剂），不染相纸留白。
        val clipBand = plan.frame == "emulsion" && (plan.bandL > 0 || plan.bandT > 0 ||
            plan.bandR > 0 || plan.bandB > 0)
        c.save()
        if (clipBand) {
            c.clipRect(
                (plan.imgX - plan.bandL).toFloat(), (plan.imgTop - plan.bandT).toFloat(),
                (plan.imgX + plan.imgW + plan.bandR).toFloat(),
                (plan.imgTop + plan.imgH + plan.bandB).toFloat(),
            )
        }
        pt.shader = LinearGradient(0f, top, 0f, top - bleed, cTop, transparent, Shader.TileMode.CLAMP)
        c.drawRect(left - bleed, top - bleed, right + bleed, top, pt)
        pt.shader = LinearGradient(0f, bottom, 0f, bottom + bleed, cBottom, transparent, Shader.TileMode.CLAMP)
        c.drawRect(left - bleed, bottom, right + bleed, bottom + bleed, pt)
        pt.shader = LinearGradient(left, 0f, left - bleed, 0f, cLeft, transparent, Shader.TileMode.CLAMP)
        c.drawRect(left - bleed, top, left, bottom, pt)
        pt.shader = LinearGradient(right, 0f, right + bleed, 0f, cRight, transparent, Shader.TileMode.CLAMP)
        c.drawRect(right, top, right + bleed, bottom, pt)
        c.restore()
    }

    /**
     * 相纸 RC 绒面微点（上游 `drawLustre`）：0.17 mm 见方的格子里随机落点、0.065 mm 圆点、
     * gray 0.12 / alpha 0.035，LCG 种子 0x5052494E54534854；[keepOut]（照片或含片夹黑边）
     * 以内不铺。正片相纸（Ilfochrome）是光面聚酯，`plan.lustre=false` 时不调用。
     */
    private fun drawLustre(c: Canvas, scale: Double, full: RectF, keepOut: RectF) {
        if (scale <= 0.0) return
        val pxPerMM = scale.toFloat()
        val wMM = full.width() / pxPerMM
        val hMM = full.height() / pxPerMM
        if (wMM <= 0f || hMM <= 0f) return
        val pitch = 0.17f
        val dotD = (0.065f * pxPerMM).coerceAtLeast(0.4f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(9, 31, 31, 31) // gray 0.12, alpha 0.035
            strokeWidth = dotD
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }
        val keepL = keepOut.left; val keepT = keepOut.top
        val keepR = keepOut.right; val keepB = keepOut.bottom
        var state = 0x5052494E54534854UL
        val batch = FloatArray(4096 * 2)
        var n = 0
        fun flush() {
            if (n > 0) { c.drawPoints(batch, 0, n * 2, paint); n = 0 }
        }
        fun next(): Float {
            state = state * 6364136223846793005UL + 1442695040888963407UL
            return ((state shr 40).toLong() and 0xFFFFFFL).toFloat() / 16777216f
        }
        var yMM = 0f
        while (yMM < hMM) {
            var xMM = 0f
            while (xMM < wMM) {
                val x = (xMM + next() * pitch) * pxPerMM
                val y = (yMM + next() * pitch) * pxPerMM
                if (!(x >= keepL && x <= keepR && y >= keepT && y <= keepB)) {
                    batch[n * 2] = x
                    batch[n * 2 + 1] = y
                    n++
                    if (n == 4096) flush()
                }
                xMM += pitch
            }
            yMM += pitch
        }
        flush()
    }

    /** 与片边同一张颗粒 tile、同一原点连续铺过照片（很轻，只为片门边没有颗粒断层）。 */
    private fun drawGrainContinuous(c: Canvas, rect: RectF, alpha: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = BitmapShader(grainTile(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        p.alpha = (255 * alpha).toInt().coerceIn(0, 255)
        c.save()
        c.clipRect(rect)
        c.drawRect(rect, p)
        c.restore()
    }

    // ------------------------------------------------------------ grain

    private fun grainTile(): Bitmap {
        grainTile?.let { return it }
        synchronized(this) {
            grainTile?.let { return it }
            val sz = 160
            val px = IntArray(sz * sz)
            val rnd = java.util.Random(20261219L)
            for (i in px.indices) {
                if (rnd.nextBoolean()) {
                    px[i] = Color.argb(4 + rnd.nextInt(20), 0, 0, 0)
                } else {
                    px[i] = Color.argb(2 + rnd.nextInt(15), 255, 246, 232)
                }
            }
            val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
            bmp.setPixels(px, 0, sz, 0, 0, sz, sz)
            grainTile = bmp
            return bmp
        }
    }

    /** 在 [full] 内、[hole] 外铺一层细颗粒（照片像素不受影响）。 */
    private fun drawGrain(c: Canvas, full: RectF, hole: RectF, alpha: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = BitmapShader(grainTile(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        p.alpha = (255 * alpha).toInt().coerceIn(0, 255)
        val clip = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addRect(full, Path.Direction.CW)
            addRect(hole, Path.Direction.CW)
        }
        c.save()
        c.clipPath(clip)
        c.drawRect(full, p)
        c.restore()
    }
}
