package com.spektra.android

import kotlin.math.ln
import kotlin.math.pow

/**
 * 从 PhotonCamera 1.17.1.1（Apache-2.0）照搬的验证算法集中地。
 *
 * 这里只放**纯函数**：不绑定 Photon 的 CameraState / SafeImage / native 库，
 * 可以直接被 Deyva 的 CamEngine / CamGl 调用。每一处都标注了上游出处，
 * 方便对照上游后续版本同步。
 */
object PhotonAlgorithms {

    /**
     * 色温（Kelvin）→ Camera2 RGGB 白平衡增益。
     *
     * 照搬 PhotonCamera `Camera2Controller.kt:kelvinToRggbGains`：
     * Tanner Helland 黑体色温近似 + Camera2 特定增益（R/B ×2，G 归一化）。
     * 参考上游注释里的 StackOverflow 验证帖。输入 2000–10000K。
     *
     * @return floatArrayOf(redGain, greenEvenGain, greenOddGain, blueGain)
     */
    fun kelvinToRggb(kelvin: Int): FloatArray {
        val k = kelvin.coerceIn(2000, 10000)
        val temperature = k / 100.0f
        var red: Float
        var green: Float
        var blue: Float

        if (temperature <= 66f) {
            red = 255f
        } else {
            red = (329.698727446 * (temperature - 60.0).toDouble().pow(-0.1332047592)).toFloat()
                .coerceIn(0f, 255f)
        }

        green = if (temperature <= 66f) {
            (99.4708025861 * ln(temperature.toDouble()) - 161.1195681661).toFloat()
        } else {
            (288.1221695283 * (temperature - 60.0).toDouble().pow(-0.0755148492)).toFloat()
        }
        green = green.coerceIn(0f, 255f)

        blue = when {
            temperature >= 66f -> 255f
            temperature <= 19f -> 0f
            else -> (138.5177312231 * ln((temperature - 10).toDouble()) - 305.0447927307).toFloat()
                .coerceIn(0f, 255f)
        }

        return floatArrayOf(
            (red / 255f) * 2f,
            green / 255f,
            green / 255f,
            (blue / 255f) * 2f,
        )
    }

    /**
     * 色温 → 最接近的 AWB 预设模式（设备不支持手动 WB 时的回退）。
     * 照搬 PhotonCamera `Camera2Controller.kt:kelvinToPresetAwbMode`。
     */
    fun kelvinToPresetAwb(kelvin: Int): Int {
        // 上游用 CameraMetadata 常量；这里用 CaptureRequest 的同名常量，数值一致。
        val WARM = android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT
        val COOL = android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT
        val DAY = android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT
        val AUTO = android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_AUTO
        return when {
            kelvin < 3000 -> WARM
            kelvin < 4000 -> android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_WARM_FLUORESCENT
            kelvin < 5000 -> android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT
            kelvin < 6500 -> DAY
            kelvin < 7500 -> android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
            kelvin < 8500 -> android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_SHADE
            else -> COOL
        }.let { if (it == 0) AUTO else it }
    }
}
