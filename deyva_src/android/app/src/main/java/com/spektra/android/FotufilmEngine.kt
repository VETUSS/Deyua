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
/** 一次冲洗的结果：8 bit 位图给预览/JPEG/PNG，[frame16] 只在要真 16 位时存在。 */
class FotuOut(val bitmap: Bitmap, val frame16: Frame16?, val width: Int, val height: Int)

object FotufilmEngine {

    /**
     * 整幅输出平面缓存。
     *
     * native 侧要求三个平面都是 `outputWidth × outputHeight` 大小，4000×3000 一份
     * 就是 48 MB、三份 144 MB。每次冲洗都重新 allocateDirect 会在原生堆里反复留
     * 144 MB 的洞 —— 实测就是这么碎的：最后一次 48 MB 的 Bitmap 分配直接失败
     * （"malloc_space fragmentation"）。所以按尺寸缓存、跨次复用。
     */
    private var cacheW = 0
    private var cacheH = 0
    private var cacheR: ByteBuffer? = null
    private var cacheG: ByteBuffer? = null
    private var cacheB: ByteBuffer? = null

    private fun outputPlanes(w: Int, h: Int): Array<ByteBuffer> {
        if (w != cacheW || h != cacheH || cacheR == null) {
            cacheR = directFloats(w * h)
            cacheG = directFloats(w * h)
            cacheB = directFloats(w * h)
            cacheW = w; cacheH = h
            Log.i(TAG, "输出平面重建 ${w}x${h}（3 × ${w * h * 4 / 1048576} MB）")
        }
        return arrayOf(cacheR!!, cacheG!!, cacheB!!)
    }

    private const val TAG = "FotufilmEngine"
    private const val DEBUG_STATS = false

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
        if (!hasAnyPack(ctx)) {
            return "没有胶片档案：把 .fswp 放到 ${dir(ctx).absolutePath}（或 assets/fotufilm/）"
        }
        return null
    }

    /**
     * 已安装的档案，按文件名。
     *
     * **只读，不铺**：铺设由调用方在 IO 线程先调 [provision]。曾经这两件事
     * 绑在一起，结果"为了不阻塞主线程"把 provision 摘掉后忘了补调用，
     * 界面上就成了"0 支可用、41 支未安装"。
     */
    fun packs(ctx: android.content.Context): List<File> {
        return dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".fswp") }?.sortedBy { it.name }
            ?: emptyList()
    }

    /**
     * 把 assets 里 fotufilm 目录下的 .fswp 铺到 filesDir（只铺一次）。
     *
     * 走文件而不是直接读 assets：`adb push` 增删档案是上游约定的运维方式，
     * 两条路共用同一个目录才不会出现"patch 了但界面没变"。
     */
    /**
     * 有没有档案 —— **只看，不铺**。
     *
     * 铺档案是 15 MB 的 IO，绝不能在这个函数里做：它会被 Compose 的 remember 调用，
     * 也就是在主线程上跑，首次切到 FotoFilm 会直接卡住界面（甚至 ANR）。
     * 真正的铺设由界面在 IO 协程里调 [provision]。
     */
    fun hasAnyPack(ctx: android.content.Context): Boolean =
        dir(ctx).listFiles { f -> f.name.endsWith(".fswp") }?.isNotEmpty() == true ||
            runCatching { ctx.assets.list("fotufilm")?.any { it.endsWith(".fswp") } == true }
                .getOrDefault(false)

    /** 返回铺设后目录里的档案数（0 表示 assets 里没有或全部拷贝失败）。 */
    fun provision(ctx: android.content.Context): Int {
        val d = dir(ctx)
        if (d.listFiles { f -> f.name.endsWith(".fswp") }?.isNotEmpty() == true) {
            return d.listFiles { f -> f.name.endsWith(".fswp") }?.size ?: 0
        }
        val names = runCatching { ctx.assets.list("fotufilm") }.getOrNull() ?: return 0
        names.filter { it.endsWith(".fswp") }.forEach { n ->
            runCatching {
                ctx.assets.open("fotufilm/$n").use { i ->
                    File(d, n).outputStream().use { o -> i.copyTo(o) }
                }
            }.onFailure { Log.w(TAG, "铺档案 $n 失败：${it.message}") }
        }
        return d.listFiles { f -> f.name.endsWith(".fswp") }?.size ?: 0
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
    fun render(
        ctx: android.content.Context, src: Bitmap, cfg: FotufilmCfg, sixteen: Boolean = false,
    ): FotuOut? {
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
            Log.i(TAG, "pack ${file.name} ${pw}x${ph} mask=0x${Integer.toHexString(info[2])} seed=${info[3]}")
            val halo = FotufilmNative.nativeMaxHalo(handle).coerceAtLeast(0)
            Log.i(TAG, "pack halo=$halo")
            if (pw <= 0 || ph <= 0) { lastError = "档案尺寸非法 $pw×$ph"; return null }

            // 档案尺寸固定（4000×3000）。直接 createScaledBitmap 会把 3:2 / 竖幅
            // 拉变形 —— 颗粒尺度对了、画面却歪了。先按档案比例居中裁，再缩放。
            val work = fitToFrame(src, pw, ph)

            val out = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
            // 16 位是**真**的：引擎给的本来就是线性浮点，直接按 16 bit 量化写出去，
            // 不是把 8 bit 乘 257 拉开（那是 r171.13 修掉的假 16 位）。
            // rgba16 每像素 4 个 short，4000×3000 是 96 MB —— 只在选了 TIFF 16 时分配。
            val rgba16 = if (sixteen) ShortArray(pw * ph * 4) else null
            // 曝光 + 场景光源都作用在**线性光**域：曝光是整体乘 2^EV（这就是"多给一档光"的
            // 定义）；光源色温在黑体轨迹上取通道增益，再除以 5500K 的基准 —— 是近似，
            // 不是把场景光谱重新送进胶片的 81 波段模型（那需要 pack 里的光谱样本重算）。
            val gains = colorGains(cfg, work)
            val gr = gains[0]; val gg = gains[1]; val gb = gains[2]
            val stripRows = 256
            val w = pw
            // **输出平面必须是整幅画布**：native 侧 writePlane 按 outputWidth × outputHeight
            // 校验容量，按条带给会直接 ERROR_BUFFER_TOO_SMALL。三平面 4000×3000 一共
            // 144 MB，所以整轮复用、不在带内重建。
            // 三块整幅平面跨次复用：每张新图都重建 144 MB，原生堆必碎。
            val planes = synchronized(this) { outputPlanes(w, ph) }
            val outR = planes[0]; val outG = planes[1]; val outB = planes[2]
            val outRf = outR.asFloatBuffer(); val outGf = outG.asFloatBuffer(); val outBf = outB.asFloatBuffer()
            val encoded = IntArray(w * stripRows)
            val knee = shoulderKnee(cfg.filmId)
            var top = 0
            while (top < ph) {
                val ih = min(stripRows, ph - top)
                val inTop = (top - halo).coerceAtLeast(0)
                val inBot = min(ph, top + ih + halo)
                val inH = inBot - inTop
                val countIn = w * inH

                val ins = synchronized(this) { inputPlanes(countIn) }
                val inR = ins[0]; val inG = ins[1]; val inB = ins[2]
                if (scratchPx.size < countIn) scratchPx = IntArray(countIn)
                val px = scratchPx
                work.getPixels(px, 0, w, 0, inTop, w, inH)
                decodeInto(px, countIn, inR.asFloatBuffer(), inG.asFloatBuffer(), inB.asFloatBuffer(),
                    gr, gg, gb)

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
                if (top == 0 && DEBUG_STATS) {
                    Log.i(TAG, "in  R ${stats(inR, countIn)}")
                    Log.i(TAG, "out R ${stats(outR, w * ih)} G ${stats(outG, w * ih)} B ${stats(outB, w * ih)}")
                }
                top += ih
            }

            // 印相/扫描这一段：引擎交出来的是**底片**（彩色包实测只有 0.02–0.27，
            // 黑白包 0.008–0.72）。真实链条里这是"印到相纸上/扫描仪定黑白场"的那一步，
            // 上游把它留给宿主（JNI 注释："sRGB 编码必须由宿主完成"）。
            // 这里按画面自己的直方图定每个通道的黑白场 —— 等同于彩扩机的自动校色。
            val levels = autoLevels(outRf, outGf, outBf, w * ph)

            var y = 0
            while (y < ph) {
                val rows = min(stripRows, ph - y)
                val n = w * rows
                outRf.position(y * w); outGf.position(y * w); outBf.position(y * w)
                encodeInto(outRf, outGf, outBf, n, encoded, knee, levels)
                out.setPixels(encoded, 0, w, 0, y, w, rows)
                if (rgba16 != null) {
                    outRf.position(y * w); outGf.position(y * w); outBf.position(y * w)
                    // rgba16 每像素 4 个 short，基址必须 ×4；只传 y*w 会让后面几条带
                    // 盖回前面的行，成品上只有顶上一条有画面、其余全黑。
                    encodeInto16(outRf, outGf, outBf, n, rgba16, y * w * 4, knee, levels)
                }
                y += rows
            }
            if (work !== src) work.recycle()
            // 直接交档案帧（4000×3000），**不**放大回源图尺寸：放大不增加任何真实信息，
            // 却要多占一份 24 MP ≈ 96 MB 的位图 —— 低内存机上正好是压垮的那一下。
            return FotuOut(out, rgba16?.let { Frame16(it, pw, ph) }, pw, ph)
        } catch (t: Throwable) {
            lastError = "冲洗异常：${t.message}"
            Log.w(TAG, "render 失败", t)
            return null
        } finally {
            FotufilmNative.nativeReleasePack(handle)
        }
    }

    /**
     * 曝光 × 光源色温 → 线性 RGB 增益。
     *
     * 色温用黑体轨迹的常用近似（Tanner Helland），再除以 5500K 的值归一到 1 ——
     * 这样"0 或 5500K"就是不变换，避免默认状态下悄悄改了颜色。
     */
    private fun colorGains(cfg: FotufilmCfg, work: Bitmap): FloatArray {
        // 自动曝光基准：引擎的感光曲线是"场景光"进、密度出，给它一帧白点=1 的
        // 绝对线性值会整体过曝（实测：直方图被压进 0.63–0.92，整幅发白）。
        // 这里按画面中位数把它定位到 18% 灰，用户再用 ±EV 相对微调 —— 和相机测光
        // 决定曝光是同一件事。
        val auto = autoGain(work)
        val ev = 2f.pow(cfg.exposureEv) * auto
        if (cfg.kelvin < 1000f) return floatArrayOf(ev, ev, ev)
        val base = planck(5500f)
        val t = planck(cfg.kelvin)
        return floatArrayOf(ev * t[0] / base[0], ev * t[1] / base[1], ev * t[2] / base[2])
    }

    /** 采样求中位亮度，返回把中位压到 18% 需要乘的系数（限幅，防极端图爆掉）。 */
    private fun autoGain(work: Bitmap): Float {
        val w = work.width; val h = work.height
        val stepX = (w / 96).coerceAtLeast(1)
        val stepY = (h / 96).coerceAtLeast(1)
        val samples = ArrayList<Float>(4096)
        val row = IntArray(w)
        var y = 0
        while (y < h) {
            work.getPixels(row, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val p = row[x]
                val lr = DECODE[(p ushr 16) and 0xFF]
                val lg = DECODE[(p ushr 8) and 0xFF]
                val lb = DECODE[p and 0xFF]
                samples.add(0.2126f * lr + 0.7152f * lg + 0.0722f * lb)
                x += stepX
            }
            y += stepY
        }
        if (samples.isEmpty()) return 1f
        samples.sort()
        val median = samples[samples.size / 2]
        val g = if (median <= 1e-4f) 1f else 0.18f / median
        return g.coerceIn(0.05f, 20f)
    }

    private fun planck(kelvin: Float): FloatArray {
        val t = (kelvin / 100f)
        val r = if (t <= 66f) 255f else 329.698727446f * (t - 60f).pow(-0.1332047592f)
        val g = if (t <= 66f) 99.4708025861f * kotlin.math.ln(t) - 161.1195681661f
                else 288.1221695283f * (t - 60f).pow(-0.0755148492f)
        val b = when {
            t >= 66f -> 255f
            t <= 19f -> 0f
            else -> 138.5177312231f * kotlin.math.ln(t - 10f) - 305.0447927307f
        }
        return floatArrayOf(
            r.coerceIn(1f, 255f) / 255f, g.coerceIn(1f, 255f) / 255f, b.coerceIn(1f, 255f) / 255f,
        )
    }

    /**
     * 居中裁成档案比例 + 缩放，一次完成。
     *
     * 用 `createBitmap(src, x, y, w, h, matrix, true)` 而不是"先裁一张、再缩一张"：
     * 后者在 4000×3000 上是多一份 42 MB 的中间位图，原生堆一碎就轮到它 OOM。
     */
    private fun fitToFrame(src: Bitmap, pw: Int, ph: Int): Bitmap {
        if (src.width == pw && src.height == ph) return src
        val targetAspect = pw.toFloat() / ph
        val srcAspect = src.width.toFloat() / src.height
        val cw: Int; val ch: Int; val cx: Int; val cy: Int
        if (srcAspect > targetAspect) {
            cw = (src.height * targetAspect).toInt().coerceAtMost(src.width); ch = src.height
            cx = (src.width - cw) / 2; cy = 0
        } else {
            cw = src.width; ch = (src.width / targetAspect).toInt().coerceAtMost(src.height)
            cx = 0; cy = (src.height - ch) / 2
        }
        val m = android.graphics.Matrix().apply {
            setScale(pw.toFloat() / cw, ph.toFloat() / ch)
        }
        return Bitmap.createBitmap(src, cx, cy, cw, ch, m, true)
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
    /** 线性 → sRGB 8bit 的查表（4096 级 + 线性插值），省掉每像素三次 pow。 */
    private val ENCODE = FloatArray(4097) { i ->
        val v = i / 4096f
        if (v <= 0.0031308f) 12.92f * v else 1.055f * v.pow(1f / 2.4f) - 0.055f
    }

    private val DECODE = FloatArray(256) { i ->
        val c = i / 255f
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }

    private var scratchPx: IntArray = IntArray(0)
    private var inCacheN = 0
    private var inCacheR: ByteBuffer? = null
    private var inCacheG: ByteBuffer? = null
    private var inCacheB: ByteBuffer? = null

    /** 条带输入平面：按出现过的最大条带缓存，避免每带 3 次 allocateDirect。 */
    private fun inputPlanes(count: Int): Array<ByteBuffer> {
        if (inCacheR == null || inCacheN < count) {
            inCacheR = directFloats(count)
            inCacheG = directFloats(count)
            inCacheB = directFloats(count)
            inCacheN = count
        }
        return arrayOf(inCacheR!!, inCacheG!!, inCacheB!!)
    }

    private fun directFloats(count: Int): ByteBuffer =
        ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())

    private fun decodeInto(pixels: IntArray, count: Int, r: java.nio.FloatBuffer,
                           g: java.nio.FloatBuffer, b: java.nio.FloatBuffer,
                           gr: Float, gg: Float, gb: Float) {
        r.position(0); g.position(0); b.position(0)
        val m0 = SRGB_TO_REC2020[0]; val m1 = SRGB_TO_REC2020[1]; val m2 = SRGB_TO_REC2020[2]
        val m3 = SRGB_TO_REC2020[3]; val m4 = SRGB_TO_REC2020[4]; val m5 = SRGB_TO_REC2020[5]
        val m6 = SRGB_TO_REC2020[6]; val m7 = SRGB_TO_REC2020[7]; val m8 = SRGB_TO_REC2020[8]
        for (i in 0 until count) {
            val p = pixels[i]
            val lr = DECODE[(p ushr 16) and 0xFF]
            val lg = DECODE[(p ushr 8) and 0xFF]
            val lb = DECODE[p and 0xFF]
            r.put((m0 * lr + m1 * lg + m2 * lb) * gr)
            g.put((m3 * lr + m4 * lg + m5 * lb) * gg)
            b.put((m6 * lr + m7 * lg + m8 * lb) * gb)
        }
    }

    /** 线性 Display P3 → sRGB 8bit，带肩部与 clamp。 */
    private fun encodeInto(r: java.nio.FloatBuffer, g: java.nio.FloatBuffer,
                           b: java.nio.FloatBuffer, count: Int, out: IntArray, knee: Float,
                           lv: Levels) {
        for (i in 0 until count) {
            val pr = norm(r.get(), lv.bl[0], lv.wh[0])
            val pg = norm(g.get(), lv.bl[1], lv.wh[1])
            val pb = norm(b.get(), lv.bl[2], lv.wh[2])
            val sr = P3_TO_SRGB[0] * pr + P3_TO_SRGB[1] * pg + P3_TO_SRGB[2] * pb
            val sg = P3_TO_SRGB[3] * pr + P3_TO_SRGB[4] * pg + P3_TO_SRGB[5] * pb
            val sb = P3_TO_SRGB[6] * pr + P3_TO_SRGB[7] * pg + P3_TO_SRGB[8] * pb
            out[i] = (0xFF shl 24) or (code(sr, knee) shl 16) or (code(sg, knee) shl 8) or code(sb, knee)
        }
    }

    /** 与 [encodeInto] 同一条曲线，但量化到 16 bit（0…65535），写进 rgba16 平面。 */
    private fun encodeInto16(
        r: java.nio.FloatBuffer, g: java.nio.FloatBuffer, b: java.nio.FloatBuffer,
        count: Int, dst: ShortArray, basePixel: Int, knee: Float, lv: Levels,
    ) {
        var p = basePixel
        for (i in 0 until count) {
            val pr = norm(r.get(), lv.bl[0], lv.wh[0])
            val pg = norm(g.get(), lv.bl[1], lv.wh[1])
            val pb = norm(b.get(), lv.bl[2], lv.wh[2])
            val sr = P3_TO_SRGB[0] * pr + P3_TO_SRGB[1] * pg + P3_TO_SRGB[2] * pb
            val sg = P3_TO_SRGB[3] * pr + P3_TO_SRGB[4] * pg + P3_TO_SRGB[5] * pb
            val sb = P3_TO_SRGB[6] * pr + P3_TO_SRGB[7] * pg + P3_TO_SRGB[8] * pb
            dst[p] = code16(sr, knee).toShort()
            dst[p + 1] = code16(sg, knee).toShort()
            dst[p + 2] = code16(sb, knee).toShort()
            dst[p + 3] = 0xFFFF.toShort()
            p += 4
        }
    }

    private fun code16(x: Float, knee: Float): Int {
        var v = x
        if (knee < 1f && v > knee) {
            val over = v - knee; val room = 1f - knee
            v = knee + room * over / (over + room)
        }
        if (v <= 0f) return 0
        if (v >= 1f) return 65535
        val pos = v * 4096f
        val idx = pos.toInt()
        val frac = pos - idx
        val e0 = ENCODE[idx]
        val e = e0 + (ENCODE[idx + 1] - e0) * frac
        return ((e * 65535f + 0.5f).toInt()).coerceIn(0, 65535)
    }

    /** 每通道的 [黑场, 白场]。空图或对比度极低时退回 0/1。 */
    private class Levels(val bl: FloatArray, val wh: FloatArray)

    private fun autoLevels(
        r: java.nio.FloatBuffer, g: java.nio.FloatBuffer, b: java.nio.FloatBuffer, count: Int,
    ): Levels {
        val stride = (count / 60000).coerceAtLeast(1)
        val order = intArrayOf(0, 1, 2)
        val arrays = arrayOf(FloatArray(count / stride + 1), FloatArray(count / stride + 1), FloatArray(count / stride + 1))
        var n = 0
        r.position(0); g.position(0); b.position(0)
        var i = 0
        while (i < count) {
            arrays[0][n] = r.get(i); arrays[1][n] = g.get(i); arrays[2][n] = b.get(i)
            n++
            i += stride
        }
        // **三个通道共用同一个黑白场**。
        //
        // 按通道各定一套（自动白平衡）会把胶片自身的色偏一起抹平：实测 Portra 400
        // 和 Gold 200 出来的差异只剩 1.2/255，等于所有卷都长一个样 —— 那还不如不做。
        // 彩色包确实有偏蓝（B 比 R 高约三成），但那是这支卷成像的一部分，该保留。
        // 这里只做"整幅底片压进可显示范围"这一件事，用三通道并集取分位数。
        val lo = FloatArray(n); val hi = FloatArray(n)
        var m = 0
        for (i in 0 until n) {
            lo[i] = minOf(arrays[0][i], arrays[1][i], arrays[2][i])
            hi[i] = maxOf(arrays[0][i], arrays[1][i], arrays[2][i])
            m++
        }
        java.util.Arrays.sort(lo, 0, m)
        java.util.Arrays.sort(hi, 0, m)
        val black = lo[(m * 0.004f).toInt().coerceIn(0, m - 1)]
        val white = hi[(m * 0.996f).toInt().coerceIn(0, m - 1)]
        val bl = FloatArray(3) { black }
        val wh = FloatArray(3) {
            if (white - black < 0.02f) 1f else white
        }
        if (white - black < 0.02f) { bl.fill(0f) }
        return Levels(bl, wh)
    }

    private fun stats(buf: ByteBuffer, count: Int): String {
        val f = buf.asFloatBuffer(); f.position(0)
        var mn = Float.MAX_VALUE; var mx = -Float.MAX_VALUE; var sum = 0.0
        val n = min(count, 400_000)
        for (i in 0 until n) {
            val v = f.get(i)
            if (v < mn) mn = v
            if (v > mx) mx = v
            sum += v
        }
        return "n=$n min=%.4f max=%.4f mean=%.4f".format(mn, mx, sum / n)
    }

    /** 黑白场归一 + 轻微 S 形肩部，把底片压进可显示的范围。 */
    private fun norm(v: Float, black: Float, white: Float): Float {
        val t = (v - black) / maxOf(white - black, 1e-5f)
        return if (t <= 0f) 0f else if (t >= 1f) 1f else t
    }

    private fun code(x: Float, knee: Float): Int {
        var v = x
        if (knee < 1f && v > knee) {
            val over = v - knee; val room = 1f - knee
            v = knee + room * over / (over + room)
        }
        if (v <= 0f) return 0
        if (v >= 1f) return 255
        val pos = v * 4096f
        val idx = pos.toInt()
        val frac = pos - idx
        val e0 = ENCODE[idx]
        val e = e0 + (ENCODE[idx + 1] - e0) * frac
        return ((e * 255f + 0.5f).toInt()).coerceIn(0, 255)
    }
}
