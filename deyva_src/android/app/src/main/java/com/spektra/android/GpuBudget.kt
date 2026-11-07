package com.spektra.android

import kotlin.math.min
import kotlin.math.sqrt

/**
 * [r40] 这台设备一次能渲染多少像素，以及导出该走哪条路。
 *
 * 引擎的每个平面都是 `w * h * 3 * 4` 字节的 float32，并且**整块**绑成一个
 * SSBO；超过 `maxStorageBufferRange` 的 dispatch 会被拒绝，在某些 Adreno 上
 * 直接表现为设备丢失（之后连小图都渲不出来，必须重建引擎）。
 *
 * 以前这里是一个写死的 128 MiB：等于拿最小设备的上限给所有设备定价。现在
 * 上限由引擎按设备真实值上报（`capabilities.backend.max_storage_buffer_range`），
 * 于是 256 MiB / 1 GiB 的设备能直接按原生分辨率导出，而 128 MiB 的设备会
 * 拿到它真正装得下的最大长边，并把差距如实写在导出对话框里。
 *
 * 三条约束取小：
 *  1. GPU 单块缓冲 —— 硬上限，超了不是慢，是崩；
 *  2. Java 堆 —— 渲染结果要落成 Frame16（8 B/px）再转 Bitmap（4 B/px）；
 *  3. 用户选的导出台阶 —— 比源图小就直接按那个尺寸渲染，不做「先渲全幅再缩」。
 */
object GpuBudget {

    /** 平面：3 通道 × float32。 */
    const val BYTES_PER_PX = 12.0

    /** Frame16（rgba16，8 B/px）+ ARGB_8888 Bitmap（4 B/px）。 */
    private const val HEAP_BYTES_PER_PX = 12.0

    /**
     * 片边画布相对帧面积的倍率，拿不到布局时用它兜底。
     * 135 半幅实测 1.5282（画布比画面多一圈片边与齿孔）。
     */
    const val FALLBACK_OVERSCAN_AREA = 1.53

    /** 只用硬上限的这个比例：中间平面、驱动内部缓冲、以及取整损耗都要留余量。 */
    private const val HEADROOM = 0.95

    /** 低于这个数就当引擎没报（老引擎/异常后端），退回 128 MiB 的保守值。 */
    private const val MIN_REPORTED_RANGE = 32L * 1024 * 1024
    private const val FALLBACK_RANGE = 128L * 1024 * 1024

    /** 单块 SSBO 的可用字节数。 */
    fun usableRangeBytes(engine: SpektraEngine): Long {
        val reported = engine.maxStorageBufferRange
        val range = if (reported >= MIN_REPORTED_RANGE) reported else FALLBACK_RANGE
        return (range * HEADROOM).toLong()
    }

    /**
     * 一帧最多能有多少像素（`overscanArea` = 片边画布面积倍率，关片边时为 1）。
     */
    fun maxRenderPixels(engine: SpektraEngine, overscanArea: Double = 1.0): Long {
        val area = if (overscanArea > 1.0) overscanArea else 1.0
        return (usableRangeBytes(engine) / BYTES_PER_PX / area).toLong().coerceAtLeast(1L)
    }

    /**
     * 导入时最多解多少像素。
     *
     * 取「GPU 装得下」与「堆放得下渲染结果」的较小者。这个值超过相机原生
     * 像素时，调用方不做缩放 —— 那时 `full` 档就是原生分辨率。
     *
     * 单位是**像素**而不是长边：同样 3800 长边，3:2 是 9.6 MP、4:3 是 10.8 MP，
     * 差 12%。比例要等 RAW 头读出来才知道，所以换算成长边这一步放在 native 侧做。
     */
    fun workPixels(engine: SpektraEngine, heapBytes: Long): Long {
        val pxGpu = maxRenderPixels(engine, 1.0)
        val pxHeap = (heapBytes * 0.55 / HEAP_BYTES_PER_PX).toLong()
        return min(pxGpu, pxHeap).coerceAtLeast(1L)
    }

    /** 给日志看的一个长边估计（按 3:2 折算，只用于人读）。 */
    fun estimateEdge(pixels: Long): Int =
        sqrt(pixels.toDouble() * 1.5).toInt()

    /** 导出该怎么渲：tier + 临时 live 长边 + 给用户看的一句话。null = 原样走 full。 */
    data class ExportPlan(val tier: String, val liveEdge: Int, val note: String?)

    /**
     * 导出**渲染之前**判定，绝不先试一次会顶破 SSBO 的 full。
     *
     * `overscanArea` 由调用方从当前布局的 frame→canvas 倍率外推（倍率与 tier
     * 尺寸无关，所以用 live 的布局算 full 的账也是准的）。
     *
     * 返回 null 表示预算够、且用户没选更小的台阶 —— 此时 `full` 就是源图尺寸，
     * 也就是相机原生分辨率（前提是导入时没缩）。
     */
    fun planExport(
        engine: SpektraEngine,
        srcW: Int, srcH: Int,
        overscanArea: Double,
        targetEdge: Int,
    ): ExportPlan? {
        if (srcW <= 0 || srcH <= 0) return null
        val area = if (overscanArea > 1.0) overscanArea else 1.0
        val longEdge = maxOf(srcW, srcH).toDouble()
        val frameBytes = srcW.toDouble() * srcH * area * BYTES_PER_PX
        val budget = usableRangeBytes(engine).toDouble()
        val wanted = if (targetEdge > 0) min(longEdge, targetEdge.toDouble()) else longEdge
        val overBudget = frameBytes > budget

        // 预算够、且用户要的就是全尺寸：交回 null，走 full。
        if (!overBudget && wanted >= longEdge - 1.0) return null

        // 画布面积 ∝ 长边²，反解出刚好落进预算的长边，再与用户选的台阶取小。
        val safe = if (overBudget) longEdge * sqrt(budget / frameBytes) else longEdge
        val edge = min(wanted, safe).toInt().coerceIn(640, 16384)

        val note = if (overBudget) {
            val needMiB = frameBytes / 1048576.0
            val capMiB = budget / 1048576.0
            val loss = (1.0 - edge / longEdge) * 100.0
            "全分辨率需要 ${"%.0f".format(needMiB)} MiB，本机单块上限 ${"%.0f".format(capMiB)} MiB；" +
                "本次按 $edge 长边出图（少 ${"%.1f".format(loss)}% 线性分辨率）"
        } else {
            "按所选尺寸 $edge 长边直接渲染"
        }
        return ExportPlan("live", edge, note)
    }

    /**
     * 这个错误是不是「设备已经废了」。
     *
     * 设备丢失之后同一 VkDevice 上的任何 dispatch 都会失败，包括刚失败那一张的
     * 小尺寸重试 —— 所以降档重试没有意义，只能重建引擎。
     */
    fun isDeviceLost(message: String?): Boolean {
        if (message.isNullOrBlank()) return false
        return listOf("VkResult -4", "DEVICE_LOST", "device lost", "compute dispatch failed")
            .any { message.contains(it, ignoreCase = true) }
    }
}
