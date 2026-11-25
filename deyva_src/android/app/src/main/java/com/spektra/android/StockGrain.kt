package com.spektra.android

/**
 * 每支胶片自己的颗粒度。
 *
 * 引擎的 `grain_amount` 是一个**单一标量**：它只知道"画多少颗粒"，不知道这是 Tri-X 还是 Ektar。
 * 所以在本 App 里，颗粒滑杆的 1× 曾经对所有胶片都等于同一份颗粒 —— 换胶片只换了色调和反差，
 * 颗粒结构纹丝不动。真实的差别很大：Tri-X 400 的 RMS 颗粒度是 Ektar 100 的两倍还多。
 *
 * 上游 SpektraLab 的做法（`Stock.swift:347`）是：
 * ```
 *   grain_amount = 颗粒强度 × 该胶片固有值
 * ```
 * 也就是滑杆的 1× 就是"这支胶片本来的颗粒"，往后拖才是加浓。系数取自
 * `app/SpektraLab/Resources/StockCatalog.json`，那份表本身是按厂商公布的 RMS 颗粒度
 * 折算的，没有公布值的按感光度估（`tools/gen_catalog.py`）。
 *
 * 这里只抄系数、不抄表结构：相纸（stage=printing）在表里没有系数，也本来不该有 ——
 * 颗粒是显影在负片里的，相纸只负责把它印出来。
 */
object StockGrain {

    /** 引擎 `grain_amount` 的上限（params.cpp：0.0 – 2.0），超出会被夹掉。 */
    const val MAX = 2f

    /**
     * 胶片 id → 固有颗粒度。1.0 = 中性。
     *
     * 只列 filming 阶段的胶片；没有条目的（相纸、以及将来新加的片）按 1.0 处理，
     * 也就是维持老行为，不会因为查不到表就把画面改样。
     */
    private val TABLE: Map<String, Float> = mapOf(
        // —— 柯达 彩色负片 ——
        "kodak_portra_400" to 1.06f,
        "kodak_portra_800" to 1.23f,
        "kodak_portra_800_push1" to 1.23f,
        "kodak_portra_800_push2" to 1.23f,
        "kodak_portra_160" to 0.92f,
        "kodak_portra_160nc" to 0.79f,
        "kodak_portra_160vc" to 0.69f,
        "kodak_portra_400nc" to 0.94f,
        "kodak_portra_400vc" to 0.81f,
        "kodak_gold_200" to 0.97f,
        "kodak_ektar_100" to 0.79f,
        "kodak_ultramax_400" to 1.09f,
        // —— 柯达 电影负片 ——
        "kodak_vision3_50d" to 0.69f,
        "kodak_vision3_200t" to 1.01f,
        "kodak_vision3_250d" to 0.83f,
        "kodak_vision3_500t" to 1.01f,
        "kodak_verita_200d" to 1.06f,
        // CineStill 是 Vision3 去掉碳层的派生片，颗粒仍是同一套乳剂。
        // 上游表里没有 50D 这一条（他们的 catalog 只有 800T），按 250D/50D 的关系取 50D 的值。
        "cinestill_50d" to 0.69f,
        "cinestill_800t" to 1.01f,
        // —— 柯达 反转片 ——
        "kodak_ektachrome_100" to 0.88f,
        "kodak_kodachrome_64" to 1.15f,
        // —— 富士 ——
        "fujifilm_pro_400h" to 1.20f,
        "fujifilm_xtra_400" to 0.74f,
        "fujifilm_c200" to 0.70f,
        "fujifilm_velvia_100" to 0.99f,
        "fujifilm_provia_100f" to 0.96f,
        // —— 黑白 ——
        "kodak_tri_x_400" to 1.70f,
        "kodak_tmax_100" to 0.74f,
        "ilford_hp5_plus_400" to 1.49f,
        "fujifilm_neopan_acros_100_ii" to 0.64f,
    )

    /**
     * 单色片（`channel_model = bw` 的那几支胶片）。
     *
     * 只列**胶片**：`ilford_multigrade_iv_rc` 虽然也是 bw，但它是相纸，颗粒不在它身上。
     * 这份名单与 `assets/engine/profiles/` 下各 profile 的 `info.channel_model` 一一对应，
     * 加新黑白片时要一起加（成片里有没有颗粒层，就看这里）。
     */
    private val MONO: Set<String> = setOf(
        "kodak_tri_x_400",
        "kodak_tmax_100",
        "ilford_hp5_plus_400",
        "fujifilm_neopan_acros_100_ii",
    )

    /** 该胶片的固有颗粒度；不认识的按 1.0（= 维持旧行为）。 */
    fun own(filmId: String): Float = TABLE[filmId] ?: 1f

    /**
     * 真正下发给引擎的 `grain_amount`。
     *
     * 夹到 [MAX] 是因为"滑杆 2× × Tri-X 1.70"会到 3.4，而引擎只认到 2.0 ——
     * 不夹的话，两支片在滑杆后半段会长得一模一样（都被引擎截到 2.0）。
     */
    fun amount(filmId: String, strength: Float): Float =
        (strength * own(filmId)).coerceIn(0f, MAX)

    /** 单色片只该有一层颗粒：三层乳剂才分层，一层乳剂的片子分三层是凭空造噪声。 */
    fun isMono(filmId: String): Boolean = filmId in MONO
}
