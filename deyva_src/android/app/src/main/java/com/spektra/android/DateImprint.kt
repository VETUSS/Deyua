package com.spektra.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 无片边时的日期后背（r171.9.40）。
 *
 * 上游新版宿主有 date-only 路径；本工程 libfotufilmhost.so 是上一版，
 * 只在 rebate 画布上画日期（自测：dateOn@rebate diff=0.182，dateOn@bare diff=0.000）。
 * 为了让面板上的开关在裸画面上也真的有效，这里按同一套参数用客户端 Canvas 补画：
 * 有片边时交给宿主（跟画面一起过颗粒/相纸），无片边时走这一段。
 */
object DateImprint {

    fun draw(bmp: Bitmap, cfg: FotufilmCfg): Bitmap {
        if (!cfg.dateOn) return bmp
        val target = if (bmp.isMutable) bmp else bmp.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(target)
        val text = cfg.dateText.ifBlank { FotufilmEngine.autoDateText() }.replace(';', ' ').replace('|', ' ')
        if (text.isBlank()) return target

        val shortMm = if (cfg.gaugeMm > 0f) cfg.gaugeMm else 36f
        val pxPerMm = target.width / shortMm
        val insetX = max(2f, cfg.dateInsetX * pxPerMm)
        val insetY = max(2f, cfg.dateInsetY * pxPerMm)
        val size = min(target.width * 0.045f, target.height * 0.06f) *
            min(3f, max(0.4f, cfg.dateSize)) * 0.16f

        val shown = when (cfg.dateStyle) {
            "dots" -> text.map { if (it == ' ') '·' else it }.joinToString("")
            "data" -> text
            else -> text
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = if (cfg.dateStyle == "lcd") Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
            textSize = max(8f, size)
            color = ink(cfg)
            isFakeBoldText = true
        }
        val w = p.measureText(shown)
        val x = when (cfg.dateCorner) {
            "bl", "tl" -> insetX
            else -> target.width - w - insetX
        }
        val y = when (cfg.dateCorner) {
            "tl", "tr" -> insetY + p.textSize
            else -> target.height - insetY
        }
        val outline = Paint(p).apply { style = Paint.Style.STROKE; strokeWidth = max(1.5f, size * 0.12f); color = 0x99000000.toInt() }
        c.drawText(shown, x, y, outline)
        c.drawText(shown, x, y, p)
        return target
    }

    private fun ink(cfg: FotufilmCfg): Int {
        val base = when (cfg.dateInk) {
            "white" -> intArrayOf(255, 255, 255)
            "red" -> intArrayOf(255, 90, 70)
            "green" -> intArrayOf(120, 235, 130)
            else -> intArrayOf(255, 200, 110)   // amber：钨丝灯 + 橙滤镜
        }
        // 上游 dev 是曝光挡：5.5 是标准，每 +1 挡亮度翻倍；钳到可见范围。
        val k = min(1.6, max(0.35, 2.0.pow((cfg.dateEv - 5.5) / 8.0)))
        fun ch(v: Int) = min(255, (v * k).toInt())
        return Color.rgb(ch(base[0]), ch(base[1]), ch(base[2]))
    }
}
