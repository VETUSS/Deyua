package com.spektra.android

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import kotlin.math.min
import kotlin.math.sqrt

//
// 这台设备一次能渲染多少像素，以及导出该走哪条路。
//
// 引擎的每个平面都是 `w * h * 3 * 4` 字节的 float32，并且**整块**绑成一个
// SSBO；超过上限的 dispatch 在 Adreno 上不只是报错，而是直接把 VkDevice 弄丢
// （之后连小图都渲不出来，必须重建引擎）。
//
// [r40] 四条约束取小：
//  1. GPU 单块缓冲 —— 硬上限，超了不是慢，是崩；
//  2. Java 堆 —— 渲染结果要落成 Frame16（rgba16，8 B/px，见 HEAP_BYTES_PER_PX）；
//  3. 单帧写入上限 —— 2^24 像素，越过的行驱动永不写入（r171.11 实测）；
//  4. 用户选的导出台阶 —— 比源图小就直接按那个尺寸渲染，不做「先渲全幅再缩」。
//
// [r40.2] 第 1 条以前直接读 `capabilities.backend.max_storage_buffer_range`，
// 这是一个**假数**：Adreno 830 报 2147483647（2 GiB），那是 32 位类型的钳位，
// 不是"能分配多少"。于是 28.1 MP 的片边画布被判定"装得下"，导出走到最后一
// 步才炸：
//  · 一次 5780×4868 的导出 → `Vulkan compute dispatch failed (VkResult -4)`
//    （设备丢失，日志 20:13 那次）；
//  · 更早一次同样尺寸"成功"了，但下半幅从未被写入 —— 成品只有上面一小条。
// 两者是同一个病：画布太大，GPU 在压力边缘上不是崩就是静默丢写。
//
// 现在改为两条**能验算**的上限，取小：
//  · 实测线：任何一次导出失败都按 0.8 记下"死线"，以后不再越过它，成功后
//    再逐步放开（持久化在 SharedPreferences，跨会话有效）；
//  · 画布不许比原片更大：片边是"从照片里让出来的一圈边"，不该凭空把 22 MP
//    的画面包装成 28 MP 的画布 —— 那一圈边本身没有更多信息，却要按画布面积
//    付 GPU 内存和 dispatch 时间。
//
object GpuBudget {

    /** 平面：3 通道 × float32。 */
    const val BYTES_PER_PX = 12.0

    /**
     * 渲染结果在 **Java 堆**上每像素占多少。
     *
     * r171.11 从 12 B 改成 8 B，并给 heapBudgetPx 提高到 65%：
     *  · 只有 `Frame16.px`（rgba16 交错 → 8 B/px）真的在 Java 堆上；
     *  · `Bitmap` 的像素自 Android 8 起就在 **native** 分配（NativeAllocationRegistry），
     *    不再吃 `Runtime.maxMemory()`。旧模型把它按 4 B/px 算进来，等于每张图
     *    白白让掉三分之一的可用分辨率；
     *  · `Frame16.convert` 里那条整幅 IntArray（又一个 4 B/px）已经改成按行带写，
     *    也不再计入。
     *
     * 36.7 MP 的 ARW 因此需要 294 MB 堆：512 MB 上限（largeHeap）的 57%。
     */
    private const val HEAP_BYTES_PER_PX = 8.0

    /** 堆里只给渲染结果留这么多比例，其余留给 Compose、缩略图与 JPEG 编码。 */
    private const val HEAP_SHARE = 0.65

    /**
     * **一帧最多能完整写入多少像素。**
     *
     * 实测边界是 2^24 = 16,777,216 像素，精确到行：四组互不相干的导出都在同一个
     * 线性下标处断掉，断点以上的行恒 0（dispatch 返回成功，显存从未被写）：
     *
     *  | 帧尺寸        | 像素数    | 空行/总行 | 有内容的行数 | 断点像素   |
     *  |---------------|-----------|-----------|--------------|------------|
     *  | 6073×4051     | 24.6 MP   | 1288/4051 | 2763         | ≈16.78 M   |
     *  | 6060×4042     | 24.5 MP   | 1273/4042 | 2769         | 16,780,140 |
     *  | 6478×4321     | 28.0 MP   | 1731/4321 | 2590         | 16,778,020 |
     *  | 7028×4688     | 33.0 MP   | 2300/4688 | 2388         | 16,782,864 |
     *
     * 它不是分块大小的问题：把 `kMaxChunkPx` 从 256 K 改成 128 K（94 块 → 187 块）
     * 之后空行数**一个都没变**（1273/4042），也不是 `max_storage_buffer_range`
     * （这颗 Adreno 报 2047 MiB，那是 32 位钳位）。原因是驱动只有 24 位的全局
     * 下标：第 2^24 个线程之后写的东西落不下来。
     *
     * 这条在已发布的 r171.9.11 上同样存在（1288/4051），所以它不是这一版引入的；
     * 区别只是现在**在渲染之前**就按它算账，不再先花两次 30 秒渲出一张半幅图。
     *
     * 留 0.4% 余量：边界是 16,777,216，取 16,700,000 让长边折算不会刚好压在线上。
     */
    private const val RENDER_PX_CEILING = 16_700_000L

    /**
     * 片边画布相对帧面积的倍率，拿不到布局时用它兜底。
     * 135 半幅实测 1.5282（画布比画面多一圈片边与齿孔）。
     */
    const val FALLBACK_OVERSCAN_AREA = 1.53

    /**
     * r40.4 试过"超 16 MP 交给引擎分带"，r40.5 撤回（分带执行器丢带）。
     * 这个常量留着只为让日志和旧记录能对上，不再参与判定。
     */
    const val AUTO_STRIP_PX = 16_000_000L

    /** 与引擎 `kAutoStripRows` 同值：分带时的带高（行）。 */
    const val AUTO_STRIP_ROWS = 1024

    /** 只用硬上限的这个比例：中间平面、驱动内部缓冲、以及取整损耗都要留余量。 */
    private const val HEADROOM = 0.95

    /** 低于这个数就当引擎没报（老引擎/异常后端），退回 128 MiB 的保守值。 */
    private const val MIN_REPORTED_RANGE = 32L * 1024 * 1024
    private const val FALLBACK_RANGE = 128L * 1024 * 1024

    // ---- 实测死线 ----------------------------------------------------------
    private const val PREF = "gpu_budget"
    private const val K_BAD = "dead_canvas_px"
    private const val K_GOOD = "best_canvas_px"
    private const val K_VC = "learned_at_version"

    /** 越过死线要退多少：留 20% 余量，避免在"刚好炸"的尺寸上反复试探。 */
    private const val BACKOFF = 0.80

    @Volatile private var prefs: SharedPreferences? = null
    @Volatile private var deadPx = 0L
    @Volatile private var bestPx = 0L

    /** 启动时挂一次，读回上几次会话学到的死线。 */
    fun attach(ctx: Context) {
        if (prefs != null) return
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        deadPx = p.getLong(K_BAD, 0L)
        bestPx = p.getLong(K_GOOD, 0L)
        // [r40.5] 死线是"某个版本的引擎 + 那一刻的池状态"测出来的，两者都变了
        // 它就只是一个过时的数字。r40.4 里它把导出压到 19.7 MP，而真正的问题
        // 从来不是这个尺寸 —— 所以换版本就重测一次，别让上一版的结论继续压着。
        val vc = runCatching {
            val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
            else info.versionCode.toLong()
        }.getOrDefault(0L)
        if (vc > 0L && vc != p.getLong(K_VC, 0L)) {
            deadPx = 0L
            bestPx = 0L
            p.edit().remove(K_BAD).remove(K_GOOD).putLong(K_VC, vc).apply()
        }
        prefs = p
    }

    /** 给日志/诊断面板看的一行账。 */
    fun learnedNote(): String =
        "实测上限：死线=${if (deadPx > 0) "${deadPx / 1000000}MP" else "无"} " +
            "跑通过的最大画布=${if (bestPx > 0) "${bestPx / 1000000}MP" else "无"}"

    /**
     * 记一次实测结果（`px` = 这次要渲染的**画布**像素数，不是帧）。
     *
     * 失败就把死线压到这个尺寸以下并持久化；成功且比记住的死线还大，说明
     * 之前那次多半是偶发（过热、后台占用），把死线撤掉。
     */
    fun noteCanvas(px: Long, ok: Boolean) {
        if (px <= 0) return
        val p = prefs
        if (ok) {
            if (px > bestPx) {
                bestPx = px
                p?.edit()?.putLong(K_GOOD, px)?.apply()
            }
            // 跑通了"和死线一样大"也算反证：死线记的是画布像素，
            // 同尺寸成功就说明那次失败不是尺寸造成的（设备丢失、过热、后台占用）。
            if (deadPx in 1..px) {
                deadPx = 0L
                p?.edit()?.remove(K_BAD)?.apply()
            }
        } else if (deadPx == 0L || px < deadPx) {
            deadPx = px
            p?.edit()?.putLong(K_BAD, px)?.apply()
        }
    }

    /**
     * 驱动上报的单块可用字节数，**不含**实测死线。
     *
     * 死线是"某一次失败"的痕迹，不是这颗 GPU 的真实能力 —— 一次设备丢失
     * 也会被记进来（r171.13 之前就是这样），从此把整台机器压在小图上。
     * 用户明确要全尺寸时，用这个值去试一次，成功了再把死线清掉。
     */
    fun hardRangeBytes(engine: SpektraEngine): Long {
        val reported = engine.maxStorageBufferRange
        val range = if (reported >= MIN_REPORTED_RANGE) reported else FALLBACK_RANGE
        return (range * HEADROOM).toLong()
    }

    /** 单块 SSBO 的可用字节数：驱动上报值与实测死线取小。 */
    fun usableRangeBytes(engine: SpektraEngine): Long {
        var bytes = hardRangeBytes(engine)
        if (deadPx > 0) {
            val learned = (deadPx * BACKOFF * BYTES_PER_PX).toLong()
            if (learned < bytes) bytes = learned
        }
        return bytes
    }

    /** 当前死线（画布像素），0 = 没有。给日志用。 */
    fun deadLinePx(): Long = deadPx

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
     * 取「GPU 装得下」与「堆放得下」的较小者。**这里不再套 RENDER_PX_CEILING**：
     * 那条上限是「一帧渲染能写全多少」，与「源图能不能解到原生」是两件事。
     * 源图越大，导出的降采样质量越好（引擎从原生源重采样到 16.7 MP 的画布），
     * 而且 headroom 解码（保留 >1.0 高光）要求不缩放，套上渲染上限反而会把
     * 33 MP 的 ARW 挡在 headroom 之外。
     *
     * 单位是**像素**而不是长边：同样 3800 长边，3:2 是 9.6 MP、4:3 是 10.8 MP，
     * 差 12%。比例要等 RAW 头读出来才知道，所以换算成长边这一步放在 native 侧做。
     */
    fun workPixels(engine: SpektraEngine, heapBytes: Long): Long {
        // [r171.13] 这里用**硬上限**，不套实测死线。
        //
        // 死线记的是"上一次导出失败时的画布"，而导入只是把源图解到原生
        // （一个 12.6 MP 的平面 151 MB），跟"能不能一次写完整张画布"不是
        // 一回事。套上死线的后果是**导入就被缩掉**：用户这台机 RAW 头那行
        // 写着"设备预算 10 MP"，4096×3072 的源图从进门起就只有 3663 长边，
        // 后面无论怎么选"全尺寸"都拿不回原分辨率。
        val pxGpu = (hardRangeBytes(engine) / BYTES_PER_PX).toLong()
        val pxHeap = heapBudgetPx(heapBytes)
        return minOf(pxGpu, pxHeap).coerceAtLeast(1L)
    }

    /** Java 堆最多能容纳多少像素的渲染结果（rgba16，8 B/px）。 */
    fun heapBudgetPx(heapBytes: Long): Long =
        (heapBytes * HEAP_SHARE / HEAP_BYTES_PER_PX).toLong().coerceAtLeast(1L)

    /** 给日志看的一个长边估计（按 3:2 折算，只用于人读）。 */
    fun estimateEdge(pixels: Long): Int =
        sqrt(pixels.toDouble() * 1.5).toInt()

    /** 导出该怎么渲：tier + 临时 live 长边 + 给用户看的一句话。null = 原样走 full。 */
    data class ExportPlan(val tier: String, val liveEdge: Int, val note: String?)

    /**
     * 导出**渲染之前**判定，绝不先试一次会顶破上限的 full。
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
        kept: Double,
        overscanArea: Double,
        targetEdge: Int,
        heapBytes: Long = Runtime.getRuntime().maxMemory(),
    ): ExportPlan? {
        if (srcW <= 0 || srcH <= 0) return null
        val area = if (overscanArea > 1.0) overscanArea else 1.0
        val longEdge = maxOf(srcW, srcH).toDouble()
        val srcPx = srcW.toDouble() * srcH
        // 片边会先把照片裁到门幅，再给画布加一圈边：full 档的**画布**像素 =
        // 源像素 × 裁剩面积 × 画布/帧。少乘任何一项，预算都是错的（漏乘 kept
        // 会把画布高估一成，从而把导出尺寸白白压低一成）。
        val framePx = srcPx * (if (kept in 0.0..1.0) kept else 1.0)
        val canvasPx = framePx * area

        // 三条上限取小，单位都是**画布**像素：
        //  · 机体上限（驱动值 ∩ 实测死线）；
        //  · Java 堆上限（rgba16 渲染结果是 8 B/px，全在堆上）—— 少了这一条，
        //    源图超过堆预算时 full 会直接 OOM，而不是降一档出图；
        //  · 单帧写入上限（2^24 像素，见 RENDER_PX_CEILING）—— 越过它的行
        //    从来不会被写，以前靠渲染后的自愈去发现，等于先交 60 秒学费。
        //
        // [r171.13] **去掉了"画布不许比原片更大"这一条。**
        //
        // 它原本是为了防止"把 22 MP 的画面凭空包装成 28 MP 画布"，但那条现在
        // 由 2^24 硬上限挡着就够了。留着它的副作用是：片边一开，画布面积
        // （帧 × 1.12~1.53）就必然超过源像素数，于是**照片本身被缩小** ——
        // 用户选了"全尺寸 + 片边"，拿到的却是 3305 长边的照片，这正是
        // "导出时降画质"的第二个来源。片边是外加的一圈，照片不该为它让出分辨率。
        val capDevicePx = usableRangeBytes(engine) / BYTES_PER_PX
        val hardCapPx = hardRangeBytes(engine) / BYTES_PER_PX
        val capHeapPx = heapBudgetPx(heapBytes).toDouble()
        val capFramePx = RENDER_PX_CEILING.toDouble()
        val capByFrame = capFramePx < capHeapPx && capFramePx < capDevicePx
        val capByHeap = !capByFrame && capHeapPx < capDevicePx
        val capByDevice = !capByFrame && !capByHeap
        val capPx = minOf(capDevicePx, capHeapPx, capFramePx)
        val budget = capPx * BYTES_PER_PX

        val frameBytes = canvasPx * BYTES_PER_PX
        val wanted = if (targetEdge > 0) min(longEdge, targetEdge.toDouble()) else longEdge

        // [r171.13] **死线不是能力，是历史。**
        //
        // 它由"某一次导出失败"建立，而失败可能是设备丢失（VkResult -4）——
        // 那是这颗 VkDevice 坏了，与画布多大无关。一旦记上，预算就永久压在
        // 死线的 80% 以下；而"清死线"的条件是"成功渲出一个比死线更大的画布"，
        // 在预算压制下永远不可能发生 —— 死锁。
        //
        // 用户这台机就是这么坏掉的：一次 12.6 MP 的 PNG 导出丢了设备，
        // 之后每一次导出都被算成"本机安全上限 115 MiB"，全分辨率再也拿不到，
        // 重启也不恢复（死线持久化在 SharedPreferences，只在版本号变化时清）。
        //
        // 现在：用户明确要全尺寸、且**硬上限**装得下时，按全尺寸试一次。
        // 成功 → 导出线程会 noteCanvas(ok=true) 把死线清掉；失败 → 降档并重记。
        val learnedOnly = deadPx > 0 && capDevicePx < hardCapPx - 1
        val wantsFull = wanted >= longEdge - 1.0
        if (learnedOnly && wantsFull &&
            canvasPx <= capFramePx &&
            canvasPx <= capHeapPx &&
            canvasPx <= hardCapPx
        ) {
            return null
        }

        val overBudget = frameBytes > budget

        // 预算够、且用户要的就是全尺寸：交回 null，走 full。
        if (!overBudget && wanted >= longEdge - 1.0) return null

        // 画布面积 ∝ 长边²，反解出刚好落进预算的长边，再与用户选的台阶取小。
        val safe = if (overBudget) longEdge * sqrt(budget / frameBytes) else longEdge
        val edge = min(wanted, safe).toInt().coerceIn(640, 16384)

        val note = if (overBudget) {
            val loss = (1.0 - edge / longEdge) * 100.0
            if (capByFrame) {
                "这颗 GPU 单帧最多能完整写入 ${"%.1f".format(capFramePx / 1e6)} MP" +
                    "（实测边界 2^24 像素，越过的行永不写入）；" +
                    "全尺寸画布 ${"%.1f".format(canvasPx / 1e6)} MP，本次按 $edge 长边出图" +
                    "（少 ${"%.1f".format(loss)}% 线性分辨率）"
            } else if (capByHeap) {
                val needMiB = canvasPx * HEAP_BYTES_PER_PX / 1048576.0
                val capMiB = capHeapPx * HEAP_BYTES_PER_PX / 1048576.0
                "全分辨率需要 ${"%.0f".format(needMiB)} MiB 渲染缓冲，本机堆上限 " +
                    "${"%.0f".format(capMiB)} MiB；本次按 $edge 长边出图" +
                    "（少 ${"%.1f".format(loss)}% 线性分辨率）"
            } else {
                // 只剩设备上限这一支（capByDevice 恒为兜底）。
                val needMiB = frameBytes / 1048576.0
                val capMiB = budget / 1048576.0
                if (learnedOnly) {
                    "全分辨率需要 ${"%.0f".format(needMiB)} MiB 画布，本机实测上限 " +
                        "${"%.0f".format(capMiB)} MiB（来自上一次失败的记录）；" +
                        "本次按 $edge 长边出图（少 ${"%.1f".format(loss)}% 线性分辨率）"
                } else {
                    "全分辨率需要 ${"%.0f".format(needMiB)} MiB 画布，本机安全上限 " +
                        "${"%.0f".format(capMiB)} MiB；本次按 $edge 长边出图" +
                        "（少 ${"%.1f".format(loss)}% 线性分辨率）"
                }
            }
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
