package com.hinnka.mycamera.lut

import com.hinnka.mycamera.model.ColorRecipeParams

/**
 * 照搬 PhotonCamera 1.17.1.1 的 BaselineColorCorrection.kt 里的**数据类定义**——
 * LutImageProcessor 只用到 [LutRenderLayer] 与 [BaselineColorCorrectionTarget]。
 * 原文件里的 ColorCorrectionPipelineResolver 依赖 UserPreferences/MediaMetadata（UI/图库层），
 * 渲染器不调用，故不搬；算法本身未改。
 */
enum class BaselineColorCorrectionTarget {
    JPG,
    RAW,
    PHANTOM
}

data class BaselineColorCorrectionConfig(
    val lutId: String? = null
)

data class LutRenderLayer(
    val lutConfig: LutConfig?,
    val colorRecipeParams: ColorRecipeParams?
)

data class ResolvedColorCorrectionStack(
    val target: BaselineColorCorrectionTarget,
    val baselineLutId: String? = null,
    val creativeLutId: String? = null,
    val baselineLayer: LutRenderLayer? = null,
    val creativeLayer: LutRenderLayer? = null,
) {
    val previewLayer: LutRenderLayer?
        get() = creativeLayer ?: baselineLayer

    val hasStackedLayers: Boolean
        get() = baselineLayer != null && creativeLayer != null
}
