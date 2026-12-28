package com.hinnka.mycamera.utils

import android.graphics.Rect
import com.hinnka.mycamera.camera.AspectRatio

/** 照搬 PhotonCamera 1.17.1.1 的 BitmapUtils.calculateProcessedRect（供 YuvProcessor 用）。 */
object BitmapUtils {
    fun calculateProcessedRect(
        width: Int,
        height: Int,
        aspectRatio: AspectRatio?,
        cropRegion: Rect?,
        rotation: Int = 0
    ): Rect {
        val bitmapBounds = Rect(0, 0, width, height)
        val currentIsLandscape = width >= height
        val safeRegion = if (cropRegion != null && !cropRegion.isEmpty) {
            val regionIsLandscape = cropRegion.width() >= cropRegion.height()
            val alignedRegion = if (regionIsLandscape != currentIsLandscape) {
                Rect(cropRegion.top, cropRegion.left, cropRegion.bottom, cropRegion.right)
            } else {
                Rect(cropRegion)
            }
            if (!alignedRegion.intersect(bitmapBounds)) bitmapBounds else alignedRegion
        } else {
            bitmapBounds
        }

        val targetRatio = aspectRatio?.getValue(currentIsLandscape) ?: (width.toFloat() / height.toFloat())
        val baseWidth = safeRegion.width()
        val baseHeight = safeRegion.height()
        val srcRatio = baseWidth.toFloat() / baseHeight.toFloat()

        val finalW: Float
        val finalH: Float
        if (srcRatio > targetRatio) {
            finalH = baseHeight.toFloat()
            finalW = baseHeight * targetRatio
        } else {
            finalW = baseWidth.toFloat()
            finalH = baseWidth / targetRatio
        }

        val x = (safeRegion.left + (baseWidth - finalW) / 2f).toInt().coerceAtLeast(0)
        val y = (safeRegion.top + (baseHeight - finalH) / 2f).toInt().coerceAtLeast(0)
        val finalWInt = alignDownToEven(finalW.toInt().coerceAtMost(width - x))
        val finalHInt = alignDownToEven(finalH.toInt().coerceAtMost(height - y))

        val isSwapped = rotation == 90 || rotation == 270
        return if (isSwapped) {
            Rect(y, x, y + finalHInt, x + finalWInt)
        } else {
            Rect(x, y, x + finalWInt, y + finalHInt)
        }
    }

    private fun alignDownToEven(value: Int): Int {
        if (value <= 1) return value
        return value and 1.inv()
    }
}
