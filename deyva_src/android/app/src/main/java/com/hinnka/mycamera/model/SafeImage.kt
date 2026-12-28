package com.hinnka.mycamera.model

import android.media.Image

/**
 * 照搬 PhotonCamera 1.17.1.1 的 SafeImage。
 * 唯一改动：上游 close 时要通知 Camera2Controller 归还 reader 槽位；Deyva 直接用
 * Image.close() 即可（槽位由 ImageReader 自己管理），故把控制器换成可选回调。
 */
class SafeImage(
    val image: Image,
    private val onRelease: (() -> Unit)? = null,
) : AutoCloseable {

    val width: Int get() = image.width
    val height: Int get() = image.height
    val format: Int get() = image.format
    val planes: Array<Image.Plane> get() = image.planes
    val timestamp: Long get() = image.timestamp

    override fun close() {
        image.close()
        onRelease?.invoke()
    }
}
