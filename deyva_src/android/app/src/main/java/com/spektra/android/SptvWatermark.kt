package com.spektra.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * SPTV 趣味新闻水印（r171.9.40）。
 *
 * 从上游 SpektraLab 的 `SptvWatermark.java` 按同一套几何搬到 Kotlin：四个手绘
 * 矢量字形（72 单位框、-15.5° 广播斜体）、频道胶囊、直播角标、底部新闻条。
 * 上游用 5 个自带字体（Inter / IBMPlexMono / OPPOSans），本工程资源包没有这几个
 * ttf，回退到系统 DEFAULT / DEFAULT_BOLD / MONOSPACE；字形和布局数值保持一致。
 * 这是纯客户端叠层（上游也是 drawInto，不是宿主 slot），预览与导出共用同一段绘制。
 */
object SptvWatermark {

    data class Config(
        var on: Boolean = false,
        var preset: String = "classic",
        var style: String = "classic",   // classic | hd | redp
        var wall: String = "standard",   // thin | standard | bold
        var alpha: Float = 0.93f,
        var scale: Float = 1f,
        var broadcast: Boolean = true,
        var bug: Boolean = true,
        var live: Boolean = true,
        var bar: Boolean = true,
        var channel: String = "13",
        var sub: String = "新闻",
        var liveText: String = "直播",
        var time: String = "星期五  20:03",
        var cat: String = "各地新貌·城市发展",
        var headline: String = "文旅融合激发新活力 传统文化焕发新魅力",
        var ticker: String = "今年以来，我国经济运行总体平稳，高质量发展扎实推进。",
        var more: String = "更多资讯，敬请关注",
        var progZh: String = "新闻联播",
        var progEn: String = "XINWEN LIANBO",
    )

    private const val TOTAL_W = 251.5f
    private const val GLYPH_H = 72f
    private const val SKEW = -0.277f
    private val LAYOUT_X = floatArrayOf(0f, 67.5f, 127f, 185.5f)
    private val CHARS = charArrayOf('S', 'P', 'T', 'V')

    private val glyphs: List<Path> by lazy { listOf(glyph('S'), glyph('P'), glyph('T'), glyph('V')) }

    private fun glyph(ch: Char): Path {
        val p = Path()
        when (ch) {
            'S' -> {
                p.moveTo(60f, 0f); p.lineTo(19f, 0f)
                p.cubicTo(6.5f, 0f, 0f, 7.2f, 0f, 18.5f); p.lineTo(0f, 23.5f)
                p.cubicTo(0f, 34.5f, 6.8f, 41.5f, 19.5f, 41.5f); p.lineTo(44.5f, 41.5f)
                p.cubicTo(47.8f, 41.5f, 49.5f, 43.2f, 49.5f, 46.5f); p.lineTo(49.5f, 51.5f)
                p.cubicTo(49.5f, 54.8f, 47.8f, 56.5f, 44.5f, 56.5f); p.lineTo(2f, 56.5f)
                p.lineTo(2f, 72f); p.lineTo(45f, 72f)
                p.cubicTo(57.5f, 72f, 64f, 64.8f, 64f, 53.5f); p.lineTo(64f, 46f)
                p.cubicTo(64f, 34.5f, 57.2f, 27.5f, 44.5f, 27.5f); p.lineTo(19.5f, 27.5f)
                p.cubicTo(16.2f, 27.5f, 14.5f, 25.8f, 14.5f, 22.5f); p.lineTo(14.5f, 19.5f)
                p.cubicTo(14.5f, 16.2f, 16.2f, 14.5f, 19.5f, 14.5f); p.lineTo(60f, 14.5f)
                p.close()
            }
            'P' -> {
                p.moveTo(0f, 0f); p.lineTo(43f, 0f)
                p.cubicTo(55.8f, 0f, 62f, 7.5f, 62f, 19.5f); p.lineTo(62f, 27.5f)
                p.cubicTo(62f, 39.5f, 55.8f, 47f, 43f, 47f); p.lineTo(17f, 47f)
                p.lineTo(17f, 72f); p.lineTo(0f, 72f); p.close()
                p.moveTo(17f, 14.5f); p.lineTo(40.5f, 14.5f)
                p.cubicTo(44.2f, 14.5f, 46f, 16.5f, 46f, 20.5f); p.lineTo(46f, 26.5f)
                p.cubicTo(46f, 30.5f, 44.2f, 32.5f, 40.5f, 32.5f); p.lineTo(17f, 32.5f)
                p.close()
            }
            'T' -> {
                p.moveTo(0f, 0f); p.lineTo(62f, 0f); p.lineTo(62f, 15.5f)
                p.lineTo(39.5f, 15.5f); p.lineTo(39.5f, 72f); p.lineTo(22.5f, 72f)
                p.lineTo(22.5f, 15.5f); p.lineTo(0f, 15.5f); p.close()
            }
            else -> {
                p.moveTo(0f, 0f); p.lineTo(18.5f, 0f); p.lineTo(33f, 50.5f)
                p.lineTo(47.5f, 0f); p.lineTo(66f, 0f); p.lineTo(43.5f, 72f)
                p.lineTo(22.5f, 72f); p.close()
            }
        }
        p.fillType = Path.FillType.EVEN_ODD
        return p
    }

    private fun wallOf(key: String) = when (key) {
        "thin" -> 2.85f
        "bold" -> 4.85f
        else -> 3.75f
    }

    private fun textPaint(size: Float, color: Int, bold: Boolean, align: Paint.Align, mono: Boolean = false) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = if (mono) Typeface.MONOSPACE else if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textSize = max(1f, size)
            this.color = color
            isFakeBoldText = bold
            textAlign = align
            style = Paint.Style.FILL
        }

    private fun midBaseline(p: Paint, y: Float) = y - (p.ascent() + p.descent()) * 0.5f
    private fun topBaseline(p: Paint, y: Float) = y - p.ascent()
    private fun roundRect(c: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float, p: Paint) {
        val rad = min(r, min(w, h) * 0.5f)
        c.drawRoundRect(RectF(x, y, x + w, y + h), rad, rad, p)
    }
    private fun rgba(r: Int, g: Int, b: Int, a: Float) =
        (max(0, min(255, (a * 255f).toInt())) shl 24) or (r shl 16) or (g shl 8) or b
    private fun nz(s: String?, d: String) = if (s.isNullOrBlank()) d else s.trim()
    private fun spaced(s: String): String {
        if (s.isEmpty()) return ""
        val b = StringBuilder(s.length * 3)
        for (i in s.indices) { if (i > 0) b.append(' '); b.append(s[i]) }
        return b.toString()
    }
    private fun outlined(c: Canvas, text: String, x: Float, baseline: Float, fill: Paint, w: Float) {
        val o = Paint(fill).apply { style = Paint.Style.STROKE; strokeWidth = max(1f, w); color = 0xB8000000.toInt(); isFakeBoldText = true }
        c.drawText(text, x, baseline, o)
        c.drawText(text, x, baseline, fill)
    }

    /** 返回画完的 Bitmap；宿主解码出来的图常常是不可变的，这里复制一份再画。 */
    fun drawInto(bmp: Bitmap, cfg: Config): Bitmap {
        if (!cfg.on || bmp.isRecycled) return bmp
        val target = if (bmp.isMutable) bmp else bmp.copy(Bitmap.Config.ARGB_8888, true)
        draw(Canvas(target), target.width.toFloat(), target.height.toFloat(), cfg)
        return target
    }

    private fun draw(c: Canvas, w: Float, h: Float, cfg: Config) {
        if (w <= 0f || h <= 0f) return
        val portrait = h > w * 1.05f
        val u = (if (portrait) w * 1.24f else w) * max(0.75f, min(1.30f, cfg.scale))
        val a = max(0, min(255, (cfg.alpha * 255f).toInt()))
        if (cfg.bug) drawBug(c, w * 0.046f, h * 0.042f, u * 0.0275f, cfg, a)
        if (cfg.live && !cfg.liveText.isNullOrBlank()) {
            val liveH = u * 0.041f
            val text = cfg.liveText.trim()
            val shown = if (text.length == 2) "${text[0]} ${text[1]}" else text
            val tp = textPaint(liveH * 0.56f, Color.WHITE, true, Paint.Align.LEFT)
            val liveW = max(liveH * 2.15f, tp.measureText(shown) + liveH * 0.66f)
            drawLive(c, w * (1f - 0.045f) - liveW, h * 0.046f, liveW, liveH, shown, a)
        }
        if (cfg.bar) drawBar(c, w, h, u, cfg, a)
    }

    /** 左上角：手绘 SPTV 双线台标 + 磨砂频道胶囊 + 栏目。 */
    private fun drawBug(c: Canvas, x0: Float, y0: Float, bugH: Float, cfg: Config, alpha: Int) {
        val sptvW = (TOTAL_W / GLYPH_H) * bugH
        val shift = abs(SKEW) * bugH
        val unit = bugH / GLYPH_H
        val wall = wallOf(cfg.wall) * (if (cfg.style == "hd") 0.9f else 1f)
        c.save()
        c.saveLayerAlpha(0f, 0f, c.width.toFloat(), c.height.toFloat(), alpha)

        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x8A000000.toInt() }
        val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = wall + 1.6f; color = 0xB008101C.toInt()
        }
        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = wall; color = Color.WHITE
        }
        val redP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = wall; color = 0xFFE61A23.toInt()
        }
        for (pass in 0..2) {
            c.save()
            c.translate(x0 + shift, y0 + (if (pass == 0) bugH * 0.06f else 0f))
            c.skew(SKEW, 0f); c.scale(unit, unit)
            for (i in 0..3) {
                c.save(); c.translate(LAYOUT_X[i], 0f)
                c.drawPath(glyphs[i], when (pass) {
                    0 -> shadow
                    1 -> dark
                    else -> if (cfg.style == "redp" && CHARS[i] == 'P') redP else white
                })
                c.restore()
            }
            c.restore()
        }

        val chan = cfg.channel.trim()
        if (chan.isNotEmpty()) {
            val capH = bugH * 1.05f
            val capW = max(capH * 1.48f, chan.length * capH * 0.52f + capH * 0.58f)
            val capX = x0 + sptvW + shift + bugH * 0.14f
            val capY = y0 - bugH * 0.025f
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(capX, capY, capX, capY + capH,
                    intArrayOf(rgba(218, 230, 244, 0.78f), rgba(154, 174, 198, 0.72f), rgba(86, 108, 136, 0.80f)),
                    floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            }
            roundRect(c, capX, capY, capW, capH, capH * 0.5f, fill)
            val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = max(1.1f, bugH * 0.042f); color = 0xA6DCE8F5.toInt()
            }
            roundRect(c, capX, capY, capW, capH, capH * 0.5f, rim)
            val np = textPaint(capH * 0.72f, Color.WHITE, true, Paint.Align.CENTER)
            c.drawText(chan, capX + capW * 0.5f, midBaseline(np, capY + capH * 0.53f), np)
        }
        val sub = cfg.sub.trim()
        if (sub.isNotEmpty()) {
            val centerX = x0 + (sptvW + shift) * 0.5f
            val sp = textPaint(bugH * 0.64f, 0xFFF4F7FB.toInt(), true, Paint.Align.CENTER)
            outlined(c, spaced(sub), centerX, topBaseline(sp, y0 + bugH * 1.16f), sp, max(1f, bugH * 0.035f))
        }
        c.restore(); c.restore()
    }

    /** 右上角蓝红直播胶囊。 */
    private fun drawLive(c: Canvas, x: Float, y: Float, boxW: Float, boxH: Float, text: String, alpha: Int) {
        val rad = max(1.5f, boxH * 0.055f)
        val blueH = boxH * 0.82f
        c.save(); c.saveLayerAlpha(0f, 0f, c.width.toFloat(), c.height.toFloat(), alpha)
        roundRect(c, x, y, boxW, boxH, rad, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0A3D9A.toInt() })
        c.save()
        val clip = Path().apply { addRoundRect(RectF(x, y, x + boxW, y + boxH), rad, rad, Path.Direction.CW) }
        c.clipPath(clip)
        val blue = Paint().apply { shader = LinearGradient(x, y, x, y + blueH,
            intArrayOf(0xFF3992F0.toInt(), 0xFF1664CB.toInt(), 0xFF0A3D9A.toInt()),
            floatArrayOf(0f, 0.46f, 1f), Shader.TileMode.CLAMP) }
        c.drawRect(x, y, x + boxW, y + blueH + 1f, blue)
        val red = Paint().apply { shader = LinearGradient(x, y + blueH, x, y + boxH,
            intArrayOf(0xFFE01D2A.toInt(), 0xFF9B0A13.toInt()), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP) }
        c.drawRect(x, y + blueH, x + boxW, y + boxH, red)
        val tp = textPaint(boxH * 0.56f, Color.WHITE, true, Paint.Align.CENTER)
        outlined(c, text, x + boxW * 0.5f, y + midBaseline(tp, blueH * 0.52f), tp, max(1f, boxH * 0.03f))
        c.restore()
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = max(1f, boxH * 0.026f); color = 0x5CFFFFFF.toInt()
        }
        roundRect(c, x + 0.6f, y + 0.6f, boxW - 1.2f, boxH - 1.2f, max(1f, rad - 0.5f), rim)
        c.restore(); c.restore()
    }

    /** 底部新闻条：地球栏目块 + 红色时间块 + 标题 + 跑马灯。 */
    private fun drawBar(c: Canvas, w: Float, h: Float, u: Float, cfg: Config, alpha: Int) {
        val portrait = h > w * 1.05f
        val totalH = min(h * 0.24f, u * (if (portrait) 0.215f else 0.114f))
        val yTop = h - totalH
        val upperH = totalH * 0.67f
        val tickerH = totalH - upperH
        val catH = upperH * 0.37f
        val headH = upperH - catH
        val leadW = w * (if (portrait) 0.034f else 0.046f)
        val splitX = w * (if (portrait) 0.285f else 0.192f)
        val globeW = splitX - leadW
        c.save()
        c.saveLayerAlpha(0f, 0f, c.width.toFloat(), c.height.toFloat(),
            if (cfg.broadcast) min(255, alpha + 13) else alpha)

        c.drawRect(0f, yTop + catH, leadW, yTop + upperH, Paint().apply {
            shader = LinearGradient(0f, yTop + catH, leadW, yTop + catH,
                intArrayOf(0x8F0C162C.toInt(), 0xE6081638.toInt()), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        })
        c.save(); c.clipRect(leadW, yTop, leadW + globeW, yTop + upperH)
        c.drawRect(leadW, yTop, leadW + globeW, yTop + upperH, Paint().apply {
            shader = LinearGradient(leadW, yTop, leadW, yTop + upperH,
                intArrayOf(0xFF0A3082.toInt(), 0xFF041848.toInt()), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        })
        val gr = globeW * 0.44f
        val gcx = leadW + globeW * 0.5f
        val gcy = yTop + upperH * 0.64f
        c.drawCircle(gcx, gcy, gr, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(gcx, gcy, gr,
                intArrayOf(0xFFFFE89E.toInt(), 0xFF36A0E8.toInt(), 0xFF0D4298.toInt(), 0xFF051A4D.toInt()),
                floatArrayOf(0f, 0.34f, 0.74f, 1f), Shader.TileMode.CLAMP)
        })
        val wire = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = max(0.85f, u * 0.0008f); color = 0x61A5E4FF.toInt()
        }
        for (m in -2..2) {
            val rx = gr * (0.28f + abs(m) * 0.26f)
            c.drawOval(RectF(gcx - rx, gcy - gr, gcx + rx, gcy + gr), wire)
        }
        for (lat in -1..1) c.drawOval(RectF(gcx - gr, gcy + lat * gr * 0.30f - gr * 0.22f,
            gcx + gr, gcy + lat * gr * 0.30f + gr * 0.22f), wire)
        val progZh = nz(cfg.progZh, "新闻联播")
        val progEn = nz(cfg.progEn, "XINWEN LIANBO")
        val zp = textPaint(min(upperH * 0.32f, globeW * 0.86f / max(1f, progZh.length.toFloat())), Color.WHITE, true, Paint.Align.CENTER)
        outlined(c, progZh, gcx, yTop + midBaseline(zp, upperH * 0.58f), zp, max(1f, u * 0.0028f))
        val ep = textPaint(min(upperH * 0.135f, globeW * 0.86f / max(6f, progEn.length * 0.66f)),
            0xE6EBF6FF.toInt(), true, Paint.Align.CENTER)
        c.drawText(progEn, gcx, yTop + midBaseline(ep, upperH * 0.84f), ep)
        c.restore()

        c.drawRect(0f, yTop + upperH, splitX, h, Paint().apply {
            shader = LinearGradient(0f, yTop + upperH, 0f, h,
                intArrayOf(0xFFBF131D.toInt(), 0xFFA20D16.toInt(), 0xFF82070F.toInt()),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        })
        val timeStr = nz(cfg.time, "星期五 20:03")
        val tp = textPaint(min(tickerH * 0.48f, globeW * 0.92f / max(5f, timeStr.length * 0.62f)),
            Color.WHITE, true, Paint.Align.CENTER)
        c.drawText(timeStr, leadW + globeW * 0.5f, yTop + midBaseline(tp, upperH + tickerH * 0.52f), tp)

        c.drawRect(splitX, yTop, w, yTop + catH, Paint().apply {
            shader = LinearGradient(splitX, yTop, w, yTop,
                intArrayOf(0xE008225C.toInt(), 0xC70A2A72.toInt(), 0x000A2A72.toInt()),
                floatArrayOf(0f, 0.38f, 0.64f), Shader.TileMode.CLAMP)
        })
        val catPad = u * 0.012f
        val barW = max(2.5f, u * 0.0022f)
        c.drawRect(splitX + catPad, yTop + catH * 0.22f, splitX + catPad + barW, yTop + catH * 0.78f,
            Paint().apply { color = Color.WHITE })
        val cp = textPaint(catH * 0.58f, Color.WHITE, true, Paint.Align.LEFT)
        c.drawText(nz(cfg.cat, "各地新貌·城市发展"), splitX + catPad + barW + u * 0.007f,
            yTop + midBaseline(cp, catH * 0.52f), cp)

        val headY = yTop + catH
        c.drawRect(splitX, headY, w, headY + headH, Paint().apply {
            shader = LinearGradient(splitX, headY, splitX, headY + headH,
                intArrayOf(0xFFFFFFFF.toInt(), 0xFFEFF3F8.toInt(), 0xFFD3DCE8.toInt()),
                floatArrayOf(0f, 0.56f, 1f), Shader.TileMode.CLAMP)
        })
        val headStr = nz(cfg.headline, "文旅融合激发新活力 传统文化焕发新魅力")
        val headPad = u * 0.015f
        val maxHeadW = w - splitX - headPad - u * 0.022f
        val hp = textPaint(headH * 0.62f, 0xFF0A214A.toInt(), true, Paint.Align.LEFT)
        val mw = hp.measureText(headStr)
        if (mw > maxHeadW && mw > 0f) hp.textSize = max(1f, hp.textSize * maxHeadW / mw)
        c.drawText(headStr, splitX + headPad, headY + midBaseline(hp, headH * 0.52f), hp)

        val tickY = yTop + upperH
        c.drawRect(splitX, tickY, w, h, Paint().apply {
            shader = LinearGradient(splitX, tickY, splitX, h,
                intArrayOf(0xFF082563.toInt(), 0xFF04153D.toInt()), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        })
        val tickSize = tickerH * 0.44f
        val centerY = tickY + tickerH * 0.52f
        val more = nz(cfg.more, "更多资讯，敬请关注")
        val mp = textPaint(tickSize, 0xEBEBF3FF.toInt(), false, Paint.Align.RIGHT)
        val moreX = w - u * 0.015f
        c.drawText(more, moreX, midBaseline(mp, centerY), mp)
        var left = moreX - mp.measureText(more) - u * 0.012f
        // 迷你 S[红P]TV + 新闻胶囊
        val logoH = tickerH * 0.45f
        val pillH = logoH * 1.18f
        val pp = textPaint(pillH * 0.64f, 0xFF082563.toInt(), true, Paint.Align.CENTER)
        val pillW = max(pillH * 1.72f, pp.measureText(nz(cfg.sub, "新闻")) + pillH * 0.58f)
        val pillX = left - pillW
        roundRect(c, pillX, centerY - pillH * 0.5f, pillW, pillH, pillH * 0.16f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        c.drawText(nz(cfg.sub, "新闻"), pillX + pillW * 0.5f, midBaseline(pp, centerY + pillH * 0.04f), pp)
        val sptvW = (TOTAL_W / GLYPH_H) * logoH
        val logoLeft = pillX - sptvW - abs(SKEW) * logoH - logoH * 0.18f
        val unit = logoH / GLYPH_H
        c.save()
        c.translate(logoLeft + abs(SKEW) * logoH, centerY - logoH * 0.5f)
        c.skew(SKEW, 0f); c.scale(unit, unit)
        for (i in 0..3) {
            c.save(); c.translate(LAYOUT_X[i], 0f)
            c.drawPath(glyphs[i], Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (CHARS[i] == 'P') 0xFFE61A23.toInt() else Color.WHITE
            })
            c.restore()
        }
        c.restore()
        left = logoLeft

        val tickStr = cfg.ticker.trim()
        if (tickStr.isNotEmpty()) {
            val tickLeft = splitX + headPad
            val avail = max(40f, left - tickLeft - u * 0.016f)
            val rp = textPaint(tickSize, 0xF2F2F6FF.toInt(), false, Paint.Align.LEFT)
            var out = tickStr
            if (rp.measureText(out) > avail) {
                while (out.length > 2 && rp.measureText("$out…") > avail) out = out.dropLast(1)
                out += "…"
            }
            c.drawText(out, tickLeft, midBaseline(rp, centerY), rp)
        }
        c.restore(); c.restore()
    }
}
