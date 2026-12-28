package com.hinnka.mycamera.camera

/**
 * 照搬 PhotonCamera 1.17.1.1 的 AspectRatio（原在 CameraState.kt），供 YuvProcessor 用。
 */
enum class AspectRatio(val widthRatio: Int, val heightRatio: Int) {
    RATIO_3_2(3, 2),
    RATIO_4_3(4, 3),
    RATIO_16_9(16, 9),
    RATIO_1_1(1, 1),
    RATIO_21_9(21, 9),
    XPAN(65, 24);

    fun getValue(isLandscape: Boolean): Float =
        if (isLandscape) widthRatio.toFloat() / heightRatio
        else heightRatio.toFloat() / widthRatio

    fun getDisplayName(): String = if (this == XPAN) "XPAN" else "$widthRatio:$heightRatio"

    companion object {
        fun fromString(string: String): AspectRatio =
            entries.firstOrNull { it.getDisplayName() == string } ?: RATIO_4_3
    }
}
