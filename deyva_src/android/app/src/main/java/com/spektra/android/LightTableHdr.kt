package com.spektra.android

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.nio.LongBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 观片台的 HDR 支撑。
 *
 * 灯箱是**透射光源**，它的亮度应该高于界面上任何一块 SDR 白（SDR 白点约
 * 200 nits，灯箱可以到 600–1000 nits）。屏幕要表达这件事，像素值必须允许
 * 超过线性 1.0，也就是必须有 HDR headroom。
 *
 * 做法只有一步：把窗口切到 COLOR_MODE_HDR，再用 `RGBA_F16 + EXTENDED_SRGB`
 * 的贴图当灯箱面，贴图里的值可以到 1.4 甚至更高。
 *
 * 每台机器对 color mode 的支持并不一致：不支持时 `setColorMode` 会直接抛
 * 异常。所以这里所有入口都包了 runCatching，任何一步失败都退回 SDR 绘制，
 * 页面照常可用——观片台的稳定性不能押在 HDR 上。
 */
internal object LtHdr {

    /** 是否有可用的 HDR 面板。API 34 起才有扩展 sRGB 的显示管线。 */
    fun supported(ctx: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < 34) return false
        val dm = ctx.getSystemService(DisplayManager::class.java) ?: return false
        val d = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return false
        @Suppress("DEPRECATION")
        d.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true
    }.getOrDefault(false)

    /** 记录当前 color mode，退出时原样还回去。 */
    fun prevMode(act: Activity?): Int = runCatching {
        if (Build.VERSION.SDK_INT >= 26) act?.window?.colorMode ?: ActivityInfo.COLOR_MODE_DEFAULT
        else ActivityInfo.COLOR_MODE_DEFAULT
    }.getOrDefault(ActivityInfo.COLOR_MODE_DEFAULT)

    /**
     * 切到 HDR；返回是否真的切成功（失败不抛，交给调用方回退 SDR）。
     *
     * r150：关键 —— 必须同时限制 HDR headroom。Android 官方博客《HDR and User
     * Interfaces》指出：窗口进 HDR 后，若 headroom 过高，人眼适应高峰值亮度，
     * 会让**所有 SDR 内容看起来发灰变暗**（同时对比效应），即使 SDR 亮度没变。
     * 这正是用户说的"开 HDR 预览死黑"：本 App 是 SDR UI + 一小块 HDR 照片，
     * 属于"mixed, mostly SDR"场景，官方建议 headroom 1.5~2x。
     *
     * 不设的话（r149.8 实测）连普通 SDR 位图在 HDR 窗口下 p50 都从 23 掉到 6，
     * 与位图是不是 F16 无关 —— 就是 headroom 没约束导致全屏 tone map 压暗。
     */
    fun enter(act: Activity?, headroom: Float = 1.8f): Boolean {
        if (act == null || Build.VERSION.SDK_INT < 26) return false
        return runCatching {
            act.window.colorMode = ActivityInfo.COLOR_MODE_HDR
            // API 35+ 才能限制 headroom；本项目 compileSdk=34（离线环境没有 35），
            // 所以用反射调用。运行时设备 API≥35 时方法存在，反射成功；低版本跳过。
            setHeadroom(act, headroom)
            true
        }.getOrDefault(false)
    }

    fun exit(act: Activity?, prev: Int) {
        if (act == null || Build.VERSION.SDK_INT < 26) return
        runCatching {
            act.window.colorMode = prev
            // 还原成"由系统决定"：0f 表示不指定 headroom
            setHeadroom(act, 0f)
        }
    }

    /**
     * 反射调用 Window.setDesiredHdrHeadroom(float)（API 35+）。
     * compileSdk 停留在 34（离线无 35），但运行时 API≥35 的机器上有这个方法。
     * 任何失败都静默跳过 —— headroom 是画质优化，不该影响功能。
     */
    private fun setHeadroom(act: Activity?, value: Float) {
        if (act == null || Build.VERSION.SDK_INT < 35) return
        runCatching {
            val m = android.view.Window::class.java.getMethod("setDesiredHdrHeadroom", Float::class.javaPrimitiveType)
            m.invoke(act.window, value)
            Diagnostics.log("hdr", "headroom 设置成功=$value")
        }.onFailure { Diagnostics.log("hdr", "headroom 设置失败 ${it.javaClass.simpleName}: ${it.message}") }
    }

    /**
     * 片子周围的光晕（r148.7）。
     *
     * 原来片子外那圈"漏光"是把 [glowTile] 拉伸过去画的：那是一块**满值的方块**，
     * 没有 alpha 衰减 —— 于是片外是一圈实心暖白，边界硬得像贴着一条纸。真实观片台
     * 上，灯箱的光是从片子边缘**向外渗**出去的：片边最亮，越远越淡，最后融进黑里。
     *
     * 这张 128×128 的 F16 贴图就是这股光：中心满值（会被片子本身盖住），到贴图边缘
     * alpha 线性归零，中间用 smoothstep 过渡。拉伸到片外绘制时，露出来的那一圈
     * 正好是从片边向外淡出的光。
     *
     * 颜色是**预乘**的（值乘过 alpha），Screen 混合下不会在边缘出现一圈灰边。
     * SDR 窗口里 1.55 会被 tone map 压到 1.0，但 alpha 衰减还在，
     * 所以 SDR 下照样有柔光，只是没有"比纸白更亮"的那口气。
     */
    fun halo(): ImageBitmap? = runCatching {
        if (Build.VERSION.SDK_INT < 26) return null
        val n = 128
        val bmp = Bitmap.createBitmap(
            n, n, Bitmap.Config.RGBA_F16, true,
            ColorSpace.get(ColorSpace.Named.EXTENDED_SRGB)
        )
        val buf = LongBuffer.allocate(n * n)
        val peak = 2.20f
        for (y in 0 until n) {
            for (x in 0 until n) {
                // 方框距离：0 在中心，1 在贴图边。取两轴最大值，光带是方的 ——
                // 胶片的边是直的，圆形光晕贴上去四角会空一块
                val dx = abs((x + 0.5f) / n - 0.5f) * 2f
                val dy = abs((y + 0.5f) / n - 0.5f) * 2f
                val d = max(dx, dy)
                // 内 52% 保持满值（那一段会被片子盖住），之后 smoothstep 收到 0
                val a = ((1f - d) / 0.48f).coerceIn(0f, 1f)
                val alpha = a * a * (3f - 2f * a)
                buf.put(packA(peak * alpha, peak * 0.972f * alpha, peak * 0.925f * alpha, alpha))
            }
        }
        buf.rewind()
        bmp.copyPixelsFromBuffer(buf)
        bmp.asImageBitmap()
    }.getOrNull()

    /** 和 [pack] 一样，但 alpha 可变，且颜色按预乘给（RGBA_F16 位图在 Skia 里是预乘的）。 */
    internal fun packA(r: Float, g: Float, b: Float, a: Float): Long =
        (half(a).toLong() shl 48) or
            (half(b).toLong() shl 32) or
            (half(g).toLong() shl 16) or
            half(r).toLong()

    /**
     * 灯箱发光贴片：64×64 的 F16 暖白光斑，中心 1.46、边缘 1.02。
     * 拉伸铺满灯箱时值仍然 >1，于是在 HDR 窗口里它真的比界面白更亮；
     * 在 SDR 窗口里会被色调映射压到 1.0，看着就是一块干净的暖白灯箱，不会坏。
     */
    fun glowTile(): ImageBitmap? = runCatching {
        if (Build.VERSION.SDK_INT < 26) return null
        val n = 64
        val bmp = Bitmap.createBitmap(
            n, n, Bitmap.Config.RGBA_F16, true,
            ColorSpace.get(ColorSpace.Named.EXTENDED_SRGB)
        )
        val buf = LongBuffer.allocate(n * n)
        for (y in 0 until n) {
            for (x in 0 until n) {
                val dx = (x + 0.5f) / n - 0.5f
                val dy = (y + 0.5f) / n - 0.5f
                val r = (sqrt(dx * dx + dy * dy) / 0.707f).coerceIn(0f, 1f)
                // 中心 1.46 → 边缘 1.02，平方衰减，灯箱该是"中间最亮、边缘略收"
                val f = (1f - r) * (1f - r)
                val l = 1.02f + (1.46f - 1.02f) * f
                buf.put(pack(l, l * 0.982f, l * 0.940f))
            }
        }
        buf.rewind()
        bmp.copyPixelsFromBuffer(buf)
        bmp.asImageBitmap()
    }.getOrNull()

    /** RGBA_F16 每像素 64 位：R 在低 16 位，A 在最高 16 位。
     *  internal：预览的真 HDR 位图（UltraHdrJpeg.hdrLookHdr）也走这一份打包。 */
    internal fun pack(r: Float, g: Float, b: Float): Long =
        (0x3C00L shl 48) or
            (half(b).toLong() shl 32) or
            (half(g).toLong() shl 16) or
            half(r).toLong()

    private fun half(f: Float): Int {
        if (f.isNaN()) return 0x7E00
        val bits = java.lang.Float.floatToIntBits(f)
        val sign = (bits ushr 16) and 0x8000
        val exp = (bits ushr 23) and 0xFF
        val mant = bits and 0x7FFFFF
        if (exp == 0xFF) return sign or 0x7C00
        var e = exp - 127 + 15
        if (e >= 0x1F) return sign or 0x7C00
        if (e <= 0) {
            if (e < -10) return sign
            val m = (mant or 0x800000) ushr (14 - e)
            return sign or m
        }
        var m = mant ushr 13
        if (mant and 0x1000 != 0) {
            m += 1
            if (m == 0x400) {
                m = 0; e += 1
                if (e >= 0x1F) return sign or 0x7C00
            }
        }
        return sign or (e shl 10) or m
    }
}
