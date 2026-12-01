package com.spektra.android

import android.content.Context
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * 哈苏 503CW 的快门声（r56）。
 *
 * r55 之前这里是**合成**的：按机构顺序摆四段 burst + 阻尼正弦。参数对得上"机构顺序"，
 * 但对不上**音色**。实测真机录音之后发现分错了地方：
 *
 *   攻击段（前 20 ms）  能量在 1–3 kHz 与 4–12 kHz，是宽带的金属"啪"；
 *   尾巴（20–70 ms）    **68% 的能量压在 250–500 Hz**，主峰 275 Hz —— 机身与镜筒的共鸣；
 *   60–120 Hz          只有 0.8%。真机根本"不轰"，那些低频是我脑补出来的。
 *
 * 所以 r56 直接用**真机录音**（assets/snd/shutter.wav，495 ms）：
 * 素材是 Freesound 520683「Hasselblad C500 shutter」—— CC0 公有领域，作者 Tonik1105。
 * 一次完整操作：快门「咔」→ 反光镜回位「嗒」→ 卷片机构的余响。
 * 只做了 40 Hz 高通、噪声门、归一化、淡出，波形本身一个字没改。
 * r55 的合成器留作兜底（采样缺失时才启用），因为它至少节奏是对的。
 *
 * 采样率 44.1 kHz、单声道 —— 导出时直接送进 AAC 编码器，不经过任何中间文件。
 */
object ShutterSound {

    const val SR = Pcm.SR

    /** 采样里攻击点之前留了 25 ms 的空气，播放/混流时按这个量提前对齐画面。 */
    private const val PRE = 0.0f

    private const val ASSET = "snd/shutter.wav"

    @Volatile
    private var cached: ShortArray? = null

    /** 快门落下的时刻。直接引用 [LiveFx] 的 CUT —— 声画不会因为改了一处而错开。 */
    const val AT = LiveFx.CUT

    /** 一次快门的完整长度（含余响）。 */
    private const val TAIL = 0.34f

    /** 一次快门（从 0 开始）。优先真机采样，读不到才退回合成。 */
    fun oneShot(ctx: Context): ShortArray {
        cached?.let { return it }
        // r82 起默认用合成。
        //
        // 那段真机采样（assets/snd/shutter.wav，哈苏 C500，495 ms）单独听是对的，
        // 可手机小喇叭放出来就是"长、散、闷"：反光镜回位之后还有一百多毫秒的齿轮
        // 余响，能量全摊在一个宽尾巴里，听不出"一下"。合成版把整件事压在 240 ms 内、
        // 两次瞬态清清楚楚，低频只给厚度不抢主体 —— 就是"有质感"的那一下。
        // 采样仍然保留：读不到 assets 或将来想换回去，改一行就行。
        val pcm = runCatching { synth() }.getOrNull() ?: load(ctx) ?: synth()
        cached = pcm
        return pcm
    }

    /** 整条动画的音轨：长度 [seconds] 秒，快门落在 [AT]。大部分是静音，AAC 压得极小。 */
    fun clip(ctx: Context, seconds: Float): ShortArray {
        val n = (seconds * SR).toInt().coerceAtLeast(SR / 10)
        val out = ShortArray(n)
        val src = oneShot(ctx)
        // 采样前留了 8 ms 空气：提前 8 ms 写入，让攻击点正好落在画面上
        val off = ((AT - PRE) * SR).toInt()
        if (off < n) System.arraycopy(src, 0, out, off, minOf(src.size, n - off))
        return out
    }

    /** 读 assets 里的真机录音（WAV / PCM 16 bit 单声道）。 */
    private fun load(ctx: Context): ShortArray? =
        Pcm.load(ctx, ASSET).also {
            if (it == null) Diagnostics.log("sound", "快门采样读取失败，退回合成")
        }

    /** 预览用：一次性把这段 PCM 丢给 AudioTrack，播完自己释放。 */
    /**
     * 机身快门（相机页按快门时放）。
     *
     * 和 [oneShot] 分开：那条是**冲洗/导出动画**用的整轨音源，为了让导出的片子
     * 从头到尾听感一致，保持合成版；而按下快门这一下要"真"。
     *
     * 素材本来就是真机录的（assets/snd/shutter.wav，哈苏 C500，495 ms），r82 之所以
     * 换掉，是因为原样播是"长、散、闷"：反光镜回位之后还有一百多毫秒齿轮余响。
     * r143 的做法是**只截前 235 ms**（两记实打实的撞击都在这段里），高通 120Hz
     * 去掉手机喇叭放不出的轰鸣，尾巴 85 ms 余弦收干净，再轻微软削把攻击顶出来。
     * 处理完的素材是 assets/snd/shutter2.wav。
     */
    fun play(ctx: Context) {
        val pcm = cameraPcm(ctx)
        Diagnostics.log("sound", "快门声 ${pcm.size} 样本 ${(pcm.size * 1000 / SR)}ms")
        Pcm.play(ctx, pcm, SR, sonification = true)
    }

    private const val ASSET_CAM = "snd/shutter2.wav"
    private var cachedCam: ShortArray? = null

    private fun cameraPcm(ctx: Context): ShortArray {
        cachedCam?.let { return it }
        // 新素材读不到就退回原来的整条采样，再不行用合成 —— 任何一路都不能哑掉
        val pcm = loadAsset(ctx, ASSET_CAM) ?: load(ctx) ?: synth()
        cachedCam = pcm
        return pcm
    }

    private fun loadAsset(ctx: Context, asset: String): ShortArray? =
        Pcm.load(ctx, asset).also {
            if (it == null) Diagnostics.log("sound", "快门素材 $asset 读取失败")
        }

    // ---------------------------------------------------------------- 合成
    private fun synth(): ShortArray {
        val n = (SR * TAIL).toInt()
        val wet = FloatArray(n)
        var seed = 0x2F6E2B1

        // 确定性噪声：同一个包每次听都一样，导出与预览也完全一致
        fun rnd(): Float {
            seed = seed * 1664525 + 1013904223
            return ((seed ushr 8) and 0xFFFF) / 32768f - 1f
        }

        fun add(i: Int, v: Float) {
            if (i in 0 until n) wet[i] += v
        }

        /**
         * 一段塑形过的噪声：二阶低通 + 一阶高通，再套指数包络。
         * [hpHz] 决定它"脆"还是"闷"，[lpHz] 决定它的上限在哪。
         */
        fun burst(t0: Float, tau: Float, amp: Float, lpHz: Float, hpHz: Float) {
            val i0 = (t0 * SR).toInt()
            val len = ((tau * 7f).coerceAtLeast(0.01f) * SR).toInt()
            val aLp = (1f - exp(-6.2831855f * lpHz / SR)).coerceIn(0.0005f, 1f)
            val aHp = (1f - exp(-6.2831855f * hpHz / SR)).coerceIn(0.00002f, 1f)
            var l1 = 0f
            var l2 = 0f
            var h1 = 0f
            for (i in 0 until len) {
                val tt = i / SR.toFloat()
                // 0.35 ms 起振：真机构不会瞬间到满幅，那 0.3 ms 决定"硬"还是"炸"
                val env = exp(-tt / tau) * (1f - exp(-tt / 0.00035f))
                val x = rnd()
                l1 += aLp * (x - l1)
                l2 += aLp * (l1 - l2)
                h1 += aHp * (l2 - h1)
                add(i0 + i, amp * env * (l2 - h1))
            }
        }

        /** 一根会滑音的阻尼正弦：金属件与机身的共鸣都是这个形状。 */
        fun tone(t0: Float, f0: Float, f1: Float, tau: Float, amp: Float, ph0: Float = 0f) {
            val i0 = (t0 * SR).toInt()
            val len = (tau * 7f * SR).toInt()
            var ph = ph0
            for (i in 0 until len) {
                val tt = i / SR.toFloat()
                val u = (tt / (tau * 7f)).coerceIn(0f, 1f)
                val f = f0 + (f1 - f0) * u
                ph += 6.2831855f * f / SR
                val env = exp(-tt / tau) * (1f - exp(-tt / 0.0006f))
                add(i0 + i, sin(ph) * env * amp)
            }
        }

        // ---- 1. 叶片闭合：一击。能量集中在 0–12 ms ----
        burst(0.0000f, 0.0026f, 0.72f, 16000f, 2600f)   // 高频的"脆"
        burst(0.0001f, 0.0080f, 0.92f, 7200f, 480f)     // 主体：金属壳体
        tone(0.0003f, 3150f, 2450f, 0.0082f, 0.30f)     // 短共鸣，越短越"硬"
        tone(0.0007f, 5300f, 4400f, 0.0052f, 0.22f)

        // ---- 2. 机身的重量：只负责支撑，不抢戏 ----
        tone(0.0005f, 108f, 92f, 0.062f, 0.52f)
        tone(0.0011f, 162f, 138f, 0.046f, 0.30f)

        // ---- 3. 帘幕停位：12 ms 之后第二击，比第一击闷 ----
        burst(0.0122f, 0.0042f, 0.44f, 5200f, 900f)
        tone(0.0125f, 1680f, 1400f, 0.0100f, 0.19f)
        tone(0.0129f, 268f, 244f, 0.032f, 0.26f)

        // ---- 4. 一点回位的金属细节 ----
        tone(0.0290f, 4600f, 3900f, 0.0055f, 0.09f)

        // ---- 早期反射：机身外壳不大，几根抽头就够；多了就是教堂 ----
        val out = FloatArray(n)
        System.arraycopy(wet, 0, out, 0, n)
        val taps = floatArrayOf(0.008f, 0.014f, 0.021f, 0.030f, 0.043f)
        val gains = floatArrayOf(0.15f, 0.10f, 0.070f, 0.045f, 0.028f)
        for (k in taps.indices) {
            val d = (taps[k] * SR).toInt()
            val g = gains[k]
            for (i in 0 until n - d) out[i + d] += wet[i] * g
        }
        // 扩散尾巴：极轻的一层，只负责"这不是一条干声"
        run {
            var lp = 0f
            val a = 1f - exp(-6.2831855f * 2600f / SR)
            for (i in 0 until n) {
                lp += a * (rnd() - lp)
                val tt2 = i / SR.toFloat()
                if (tt2 > 0.012f) out[i] += lp * 0.014f * exp(-(tt2 - 0.012f) / 0.09f)
            }
        }

        // ---- 归一 + 软限幅 ----
        var peak = 0f
        for (v in out) peak = maxOf(peak, kotlin.math.abs(v))
        val g = if (peak > 1e-6f) 0.92f / peak else 1f
        val pcm = ShortArray(n)
        for (i in 0 until n) {
            val v = tanh(out[i] * g * 1.15f) / tanh(1.15f) * 0.97f
            pcm[i] = (v * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }
        return pcm
    }

    private fun hash01(n: Int): Float {
        var h = n * 374761393 + 668265263
        h = (h xor (h shr 13)) * 1274126177
        h = h xor (h shr 16)
        return (h and 0x7FFFFFFF) / 2147483647f
    }
}
