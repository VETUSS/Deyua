package com.hinnka.mycamera.utils

import android.os.SystemClock

/** 照搬 PhotonCamera 1.17.1.1 的 StartupTrace 接口，measure 原样保留计时语义。 */
object StartupTrace {
    val timings = LinkedHashMap<String, Long>()

    fun mark(stage: String, detail: String? = null) {
        timings[stage] = SystemClock.elapsedRealtime()
    }

    inline fun <T> measure(stage: String, detail: String? = null, block: () -> T): T {
        val t = SystemClock.elapsedRealtime()
        return try {
            block()
        } finally {
            timings[stage] = SystemClock.elapsedRealtime() - t
        }
    }

    fun reportFullyDrawn(stage: String) {
        PLog.d("StartupTrace", "$stage: ${timings[stage]}ms")
    }
}
