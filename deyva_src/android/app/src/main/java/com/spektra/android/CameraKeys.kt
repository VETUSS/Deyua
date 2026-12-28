package com.spektra.android

/** 相机页把音量键意图挂在这里，MainActivity 只在相机页活着时转发。 */
object CameraKeys {
    @Volatile var onVolume: ((Int) -> Boolean)? = null
}
