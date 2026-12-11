package com.spektra.android

import android.graphics.Bitmap
import android.util.Log
import com.pocketccd.prototype.fotufilm.FotufilmNative
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.pow

/**
 * FotoFilm 引擎适配层（r171.9.28）。
 *
 * 上游 Fotufilm 的 Android 产物是两样东西：`libfotufilm_android.so`（Halide AOT
 * 内核 + JNI）+ 每支胶片一份 `.fswp` 档案。两者都不在源码仓库里（体积与许可），
 * 所以这里**只做"在就接上、不在就如实报未安装"**，不做假图。
 *
 * 三个硬约束来自上游，改不了：
 *  1. **档案绑定分辨率**：`.fswp` 头部写着 width×height，扩散/晕光/颗粒半径已经
 *     烘焙成那个尺寸下的像素数。输入必须精确等于它 —— 不等就先缩放到档案尺寸，
 *     出图后再缩放回来（颗粒尺度会随之变化，这是唯一的可行折中）。
 *  2. **输入是分离的三个 float 平面**（不是交错 RGB），工作空间 Rec.2020 线性光。
 *  3. **整帧内存是 6 × w × h × 4 字节**，12 MP 就是 288 MB。所以按行带跑，
 *     每带按 `maxHalo` 上下各扩一圈，带内只保留 interior 段。
 */
object FotufilmEngine {

    private const val TAG = "FotufilmEngine"

    /** 档案目录：`filesDir/fotufilm`，可由 adb push 增删。 */
    private fun dir(ctx: android.content.Context): File =
        File(ctx.filesDir, "fotufilm").apply { if (!exists()) mkdirs() }

    /** 库是否载入 + Halide 内核是否可用。 */
    val available: Boolean
        get() = FotufilmNative.loaded &&
            runCatching { FotufilmNative.nativeAvailable() }.getOrDefault(false)

    /** 未安装时给人看的原因。 */
    fun unavailableReason(ctx: android.content.Context): String? {
        if (!FotufilmNative.loaded) {
            return "缺少 libfotufilm_android.so：" +
                (FotufilmNative.loadFailure?.message ?: "未知原因")
        }
        if (!runCatching { FotufilmNative.nativeAvailable() }.getOrDefault(false)) {
            return "libfotufilm_android.so 已载入，但 Halide 内核在这个进程里不可用"
        }
        if (packs(ctx).isEmpty()) {
            return "没有胶片档案：把 .fswp 放到 ${dir(ctx).absolutePath}（或 assets/fotufilm/）"
        }
        return null
    }

    /** 已安装的档案，按文件名。首次运行会把 APK 内带的种子档案铺到 filesDir。 */
    fun packs(ctx: android.content.Context): List<File> {
        provision(ctx)
        return dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".fswp") }?.sortedBy { it.name }
            ?: emptyList()
    }

    /**
     * 把 assets 里 fotufilm 目录下的 .fswp 铺到 filesDir（只铺一次）。
     *
     * 走文件而不是直接读 assets：`adb push` 增删档案是上游约定的运维方式，
     * 两条路共用同一个目录才不会出现"patch 了但界面没变"。
     */
    private fun provision(ctx: android.content.Context) {
        val d = dir(ctx)
        if (d.listFiles { f -> f.name.endsWith(".fswp") }?.isNotEmpty() == true) return
        val names = runCatching { ctx.assets.list("fotufilm") }.getOrNull() ?: return
        names.filter { it.endsWith(".fswp") }.forEach { n ->
            runCatching {
                ctx.assets.open("fotufilm/$n").use { i ->
                    File(d, n).outputStream().use { o -> i.copyTo(o) }
                }
            }.onFailure { Log.w(TAG, "铺档案 $n 失败：${it.message}") }
        }
    }

    /** 档案 id → 文件。文件名形如 `portra400__4000x3000.fswp`，取 `__` 前那段。 */
    fun packFor(ctx: android.content.Context, filmId: String): File? =
        packs(ctx).firstOrNull {
            it.name.substringBefore("__").equals(filmId, ignoreCase = true)
        }

    /**
     * 按一支胶片冲洗一张图。返回 null 表示引擎不可用或失败（原因写日志与 [lastError]）。
     *
     * 不做片边、不做日期后背：Fotufilm 的片边是画上去的，和 Deyva 的乳剂层不是一回事。
     */
    fun render(ctx: android.content.Context, src: Bitmap, cfg: FotufilmCfg): Bitmap? {
        if (!available) { lastError = unavailableReason(ctx); return null }
        val file = packFor(ctx, cfg.filmId) ?: run {
            lastError = "没有 ${cfg.filmId}.fswp 档案"
            return null
        }
        val handle = runCatching {
            val bytes = file.readBytes()
            FotufilmNative.nativeOpenPack(bytes)
        }.getOrElse { lastError = "读取档案失败：${it.message}"; return null }
        if (handle == 0L) { lastError = "档案解析失败：${FotufilmNative.describe(-2)}"; return null }
        try {
            val info = FotufilmNative.nativePackInfo(handle) ?: run {
                lastError = "档案头部读不到"; return null
            }
            val pw = info[0]; val ph = info[1]
            val halo = FotufilmNative.nativeMaxHalo(handle).coerceAtLeast(0)
            if (pw <= 0 || ph <= 0) { lastError = "档案尺寸非法 $pw×$ph"; return null }

            // 档案尺寸固定：先缩放到它，出图后再缩回源尺寸。
            val work = if (src.width == pw && src.height == ph) src
            else Bitmap.createScaledBitmap(src, pw, ph, true)

            val out = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
            val stripRows = 256
            val w = pw
            var top = 0
            while (top < ph) {
                val ih = min(stripRows, ph - top)
                val inTop = (top - halo).coerceAtLeast(0)
                val inBot = min(ph, top + ih + halo)
                val inH = inBot - inTop
                val countIn = w * inH
                val countOut = w * ih

                val inR = directFloats(countIn); val inG = directFloats(countIn); val inB = directFloats(countIn)
                val outR = directFloats(countOut); val outG = directFloats(countOut); val outB = directFloats(countOut)
                val px = IntArray(countIn)
                work.getPixels(px, 0, w, 0, inTop, w, inH)
                decodeInto(px, countIn, inR.asFloatBuffer(), inG.asFloatBuffer(), inB.asFloatBuffer())
                px.fill(0)

                val code = FotufilmNative.nativeProcessStrip(
                    handle, inR, inG, inB, outR, outG, outB,
                    w, inH, w, ph, 0, inTop, top - inTop, ih,
                    -1, cfg.seed,
                )
                if (code != 0) {
                    lastError = FotufilmNative.describe(code)
                    Log.w(TAG, "strip ${top}..${top + ih} 失败：$lastError")
                    return null
                }
                val encoded = IntArray(countOut)
                encodeInto(outR.asFloatBuffer(), outG.asFloatBuffer(), outB.asFloatBuffer(),
                    countOut, encoded, shoulderKnee(cfg.filmId))
                out.setPixels(encoded, 0, w, 0, top, w, ih)
                top += ih
            }
            if (work !== src) work.recycle()
            return if (out.width == src.width && out.height == src.height) out
            else Bitmap.createScaledBitmap(out, src.width, src.height, true).also { out.recycle() }
        } catch (t: Throwable) {
            lastError = "冲洗异常：${t.message}"
            Log.w(TAG, "render 失败", t)
            return null
        } finally {
            FotufilmNative.nativeReleasePack(handle)
        }
    }

    @Volatile var lastError: String? = null
        private set

    /** 反转片要先压一次 SDR 肩部，负片/黑白纸不压（相纸已经吃掉了）。 */
    private fun shoulderKnee(filmId: String): Float {
        val slide = FotufilmCatalog.films.firstOrNull { it.id == filmId }?.group == "slide"
        return if (slide) 0.7f else 1f
    }

    // ---- 色彩：sRGB8 ↔ 线性 Rec.2020（数值逐位抄上游 ColorScience）----

    private val SRGB_TO_REC2020 = floatArrayOf(
        0.627403896f, 0.329283038f, 0.043313066f,
        0.069097289f, 0.919540395f, 0.011362316f,
        0.016391439f, 0.088013308f, 0.895595253f,
    )
    private val P3_TO_SRGB = floatArrayOf(
        1.22494018f, -0.224940176f, 0f,
        -0.042056955f, 1.04205695f, 0f,
        -0.019637555f, -0.078636046f, 1.09827360f,
    )
    private val DECODE = FloatArray(256) { i ->
        val c = i / 255f
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }

    private fun directFloats(count: Int): ByteBuffer =
        ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())

    private fun decodeInto(pixels: IntArray, count: Int, r: java.nio.FloatBuffer,
                           g: java.nio.FloatBuffer, b: java.nio.FloatBuffer) {
        r.position(0); g.position(0); b.position(0)
        val m0 = SRGB_TO_REC2020[0]; val m1 = SRGB_TO_REC2020[1]; val m2 = SRGB_TO_REC2020[2]
        val m3 = SRGB_TO_REC2020[3]; val m4 = SRGB_TO_REC2020[4]; val m5 = SRGB_TO_REC2020[5]
        val m6 = SRGB_TO_REC2020[6]; val m7 = SRGB_TO_REC2020[7]; val m8 = SRGB_TO_REC2020[8]
        for (i in 0 until count) {
            val p = pixels[i]
            val lr = DECODE[(p ushr 16) and 0xFF]
            val lg = DECODE[(p ushr 8) and 0xFF]
            val lb = DECODE[p and 0xFF]
            r.put(m0 * lr + m1 * lg + m2 * lb)
            g.put(m3 * lr + m4 * lg + m5 * lb)
            b.put(m6 * lr + m7 * lg + m8 * lb)
        }
    }

    /** 线性 Display P3 → sRGB 8bit，带肩部与 clamp。 */
    private fun encodeInto(r: java.nio.FloatBuffer, g: java.nio.FloatBuffer,
                           b: java.nio.FloatBuffer, count: Int, out: IntArray, knee: Float) {
        r.position(0); g.position(0); b.position(0)
        for (i in 0 until count) {
            val pr = r.get(); val pg = g.get(); val pb = b.get()
            val sr = P3_TO_SRGB[0] * pr + P3_TO_SRGB[1] * pg + P3_TO_SRGB[2] * pb
            val sg = P3_TO_SRGB[3] * pr + P3_TO_SRGB[4] * pg + P3_TO_SRGB[5] * pb
            val sb = P3_TO_SRGB[6] * pr + P3_TO_SRGB[7] * pg + P3_TO_SRGB[8] * pb
            out[i] = (0xFF shl 24) or (code(sr, knee) shl 16) or (code(sg, knee) shl 8) or code(sb, knee)
        }
    }

    private fun code(x: Float, knee: Float): Int {
        var v = x
        if (knee < 1f && v > knee) {
            val over = v - knee; val room = 1f - knee
            v = knee + room * over / (over + room)
        }
        if (v <= 0f) return 0
        if (v >= 1f) return 255
        val e = if (v <= 0.0031308f) 12.92f * v else 1.055f * v.pow(1f / 2.4f) - 0.055f
        val q = (e * 255f + 0.5f).toInt()
        return q.coerceIn(0, 255)
    }
}
