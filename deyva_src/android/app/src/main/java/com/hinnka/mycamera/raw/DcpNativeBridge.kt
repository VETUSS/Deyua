package com.hinnka.mycamera.raw

/**
 * PhotonCamera 1.17.1.1 的 DCP 解析器 JNI 桥接（照搬验证过的实现）。
 *
 * 与 MultiFrameStacker 同包名不同类，符号名由 native 库固定：
 * `Java_com_hinnka_mycamera_raw_DcpNativeBridge_parseDcpToJson`。
 * 加载的是同一个 libmy-native-lib.so（见 PhotonStackerBridge.kt 的说明）。
 */
object DcpNativeBridge {
    external fun parseDcpToJson(filePath: String): String
}
