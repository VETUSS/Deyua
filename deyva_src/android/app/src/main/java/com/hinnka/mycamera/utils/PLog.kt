package com.hinnka.mycamera.utils

import android.util.Log

/**
 * 照搬 PhotonCamera 1.17.1.1 的 PLog 接口（包名一致，供照搬的 ml/processor 源码使用）。
 * 实现转给 android.util.Log + Deyva 的 Diagnostics，保持与上游调用点签名一致。
 */
object PLog {
    fun v(tag: String, message: String) { Log.v(tag, message); diag(tag, message) }
    fun d(tag: String, message: String) { Log.d(tag, message); diag(tag, message) }
    fun i(tag: String, message: String) { Log.i(tag, message); diag(tag, message) }
    fun w(tag: String, message: String, throwable: Throwable? = null) {
        Log.w(tag, message, throwable); diag(tag, message)
    }
    fun e(tag: String, message: String, throwable: Throwable? = null) {
        Log.e(tag, message, throwable); diag(tag, message)
    }

    private fun diag(tag: String, message: String) {
        runCatching {
            com.spektra.android.Diagnostics.log("photon:$tag", message)
        }
    }
}
