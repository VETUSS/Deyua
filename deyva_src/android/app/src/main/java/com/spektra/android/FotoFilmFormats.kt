package com.spektra.android

import android.graphics.Bitmap

/**
 * 片幅格式（r171.9.60）—— 上游 `FilmFormat` / 带缩略图的格式选择器。
 *
 * 每个格式是一个「画幅比例 + 取景裁切」：选中后源图先按目标比例居中裁切（不缩放、不丢像素，
 * 只裁掉长边多出来的部分），再进几何、滤镜、宿主冲洗。默认 [ORIG] 不裁，保持旧行为。
 * 缩略图由面板按 [aspect] 现画（一张带片边精神的小示意图），不依赖位图资源。
 */
object FotoFilmFormats {

    class Format(
        val id: String,
        val label: String,
        val note: String,
        /** 宽 / 高；0 = 原样不裁。 */
        val aspect: Float,
        val mm: String,
    )

    const val ORIG = "orig"

    val ALL: List<Format> = listOf(
        Format(ORIG, "原始", "不裁切", 0f, "—"),
        Format("135", "135 全幅", "36×24", 36f / 24f, "135"),
        Format("135_half", "135 半格", "24×18 · 竖", 18f / 24f, "135"),
        Format("135_xpan", "135 宽幅", "65×24", 65f / 24f, "135"),
        Format("120_645", "120 · 6×4.5", "竖幅 4:3", 6f / 4.5f, "120"),
        Format("120_6x6", "120 · 6×6", "方画幅", 1f, "120"),
        Format("120_6x7", "120 · 6×7", "7:6", 7f / 6f, "120"),
        Format("120_6x9", "120 · 6×9", "3:2", 3f / 2f, "120"),
        Format("4x5", "4×5 大画幅", "5:4", 5f / 4f, "4×5"),
        Format("16mm", "16mm 电影", "12.5×7.4", 12.5f / 7.4f, "16mm"),
    )

    fun of(id: String): Format = ALL.firstOrNull { it.id == id } ?: ALL[0]

    fun label(id: String): String = of(id).label

    fun aspectOf(id: String): Float = of(id).aspect

    /**
     * 把源图按格式比例居中裁切。比例与原图相差 < 1%（或 orig）时原样返回同一个对象。
     */
    fun crop(src: Bitmap, formatId: String): Bitmap {
        val a = aspectOf(formatId)
        if (a <= 0f) return src
        val w = src.width
        val h = src.height
        if (w < 2 || h < 2) return src
        val cur = w.toFloat() / h.toFloat()
        if (kotlin.math.abs(cur / a - 1f) < 0.01f) return src
        val (cw, ch) = if (cur > a) {
            maxOf(1, (h * a).toInt()) to h
        } else {
            w to maxOf(1, (w / a).toInt())
        }
        if (cw == w && ch == h) return src
        val left = ((w - cw) / 2).coerceAtLeast(0)
        val top = ((h - ch) / 2).coerceAtLeast(0)
        return Bitmap.createBitmap(src, left, top, cw.coerceAtMost(w - left), ch.coerceAtMost(h - top))
    }
}
