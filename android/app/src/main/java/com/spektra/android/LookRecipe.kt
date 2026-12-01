package com.spektra.android

/**
 * 取景器的**质感配方**（r171.4，方案1）。
 *
 * 3D LUT 只能表达"逐像素颜色"，胶片的颗粒/光晕/眩光/暗角是空间相关的，进不了色立方。
 * 所以取景器里那几样由 CamGl 的着色器补。以前它们对所有胶片用同一组强度 ——
 * 换胶片只变颜色，质感纹丝不动，这就是"切了片但看着差不多"的一半原因。
 *
 * 这里按胶片种类给一组**相对强度**：Tri-X 的颗粒拉满、Ektachrome 几乎无颗粒但饱和高、
 * CineStill 光晕最强、黑白片没有眩光色。取景器把它乘到用户滑杆值上，
 * 于是切换胶片时颜色和质感一起变。
 *
 * 数值不是物理常数，是"让差异看得出来"的调校值；默认 1.0 = 保持原样。
 * 用户滑杆仍然生效，这里只是乘数，不会盖掉用户设置。
 */
internal object LookRecipe {

    data class Texture(
        val grain: Float = 1f,
        val halation: Float = 1f,
        val glow: Float = 1f,
        val vignette: Float = 1f,
        val couplers: Float = 1f,
    )

    /** 当前胶片的质感强度。未知胶片返回全 1（保持老行为）。 */
    fun forFilm(id: String): Texture {
        val grainOwn = StockGrain.own(id).toDouble()
        return when {
            // 黑白银盐：颗粒最显眼，没有彩色眩光，暗角略重。
            isBwFilm(id) || id.contains("ilford") || id.contains("delta") ||
            id.contains("tmax") || id.contains("neopan") || id.contains("hp5") ||
            id.contains("tri_x") || id.contains("plus_x") || id.contains("pan_f") ||
            id.contains("acros") || id.contains("sfx") -> Texture(
                grain = (0.55 + grainOwn * 1.45).toFloat().coerceIn(0.6f, 3.2f),
                halation = 0.45f, glow = 0.15f, vignette = 1.25f, couplers = 0.15f,
            )

            // 去碳层电影卷：红光晕最强（这是它的招牌）。
            id.startsWith("cinestill_") -> Texture(
                grain = (0.7 + grainOwn * 0.6).toFloat(),
                halation = 2.6f, glow = 1.5f, vignette = 1.1f, couplers = 1.15f,
            )

            // 电影卷：柔和光晕、低颗粒。
            id.startsWith("kodak_vision") || id.startsWith("kodak_vision2") ||
            id.contains("eterna") || id.contains("cine") -> Texture(
                grain = (0.6 + grainOwn * 0.7).toFloat(),
                halation = 1.5f, glow = 1.2f, vignette = 1.0f, couplers = 1.0f,
            )

            // 反转片：颗粒极细、色纯度高，没有明显光晕。
            isPositiveFilm(id) -> Texture(
                grain = (0.25 + grainOwn * 0.45).toFloat().coerceIn(0.2f, 0.9f),
                halation = 0.35f, glow = 0.3f, vignette = 0.85f, couplers = 1.6f,
            )

            // 高速负片：颗粒明显。
            id.contains("800") || id.contains("1600") || id.contains("3200") ||
            id.contains("p1600") -> Texture(
                grain = (0.6 + grainOwn * 1.1).toFloat(),
                halation = 1.15f, glow = 0.9f, vignette = 1.05f, couplers = 1.05f,
            )

            // 其余负片（Portra / Gold / Superia…）：中性偏柔。
            else -> Texture(
                grain = (0.5 + grainOwn * 0.85).toFloat(),
                halation = 1.0f, glow = 0.8f, vignette = 1.0f, couplers = 1.0f,
            )
        }
    }
}
