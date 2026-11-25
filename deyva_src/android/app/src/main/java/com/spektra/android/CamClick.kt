package com.spektra.android

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * 机械声。
 *
 * 参考机上每一个开关、拨杆、拨盘按下去都有一声很轻的"嗒"—— 那不是装饰音，
 * 而是让人相信"这是个实物"的关键。这里没有音频素材，所以就地合成：
 *
 *  · [click]  8 ms：塑料薄片被压下去 —— 噪声瞬态 + 3 kHz 阻尼正弦，衰减极快
 *  · [detent] 16 ms：两段瞬态（6 ms 间隔），像棘轮过了一格
 *  · [clack]  26 ms：拨杆到位 —— 700 Hz 木头顶 + 噪声，收尾更长
 *
 * 走 [SoundPool] 而不是 `MediaPlayer`：这些音效长度都在 30 ms 以内，MediaPlayer
 * 光准备就要几十毫秒，按下去会"迟到"，等于没有。SoundPool 预解码常驻，
 * 第二次起延迟只有十来毫秒。
 *
 * 合成结果写进 `cacheDir/snd`，下次启动直接复用（不重复算）。
 */
object CamClick {

    private const val SR = 44100

    private var pool: SoundPool? = null
    private var idClick = 0
    private var idDetent = 0
    private var idClack = 0
    private var loading = false

    /** 关掉所有机械声（设置页那个开关）。 */
    @Volatile var enabled = true

    fun prepare(ctx: Context) {
        if (pool != null || loading) return
        loading = true
        runCatching {
            val dir = File(ctx.cacheDir, "snd").apply { mkdirs() }
            val click = file(dir, "click.wav", { synthClick() })
            val detent = file(dir, "detent.wav", { synthDetent() })
            val clack = file(dir, "clack.wav", { synthClack() })

            val p = SoundPool.Builder()
                .setMaxStreams(6)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .build()
            idClick = p.load(click.absolutePath, 1)
            idDetent = p.load(detent.absolutePath, 1)
            idClack = p.load(clack.absolutePath, 1)
            pool = p
        }.onFailure { Diagnostics.log("cam", "机械声初始化失败：${it.javaClass.simpleName}") }
    }

    fun click(volume: Float = 0.55f) = play(idClick, volume, 1f)
    fun detent(volume: Float = 0.7f) = play(idDetent, volume, 1f + Random.nextFloat() * 0.06f)
    fun clack(volume: Float = 0.8f) = play(idClack, volume, 1f)

    private fun play(id: Int, volume: Float, rate: Float) {
        if (!enabled || id == 0) return
        runCatching { pool?.play(id, volume, volume, 1, 0, rate) }
    }

    // ------------------------------------------------------------------ 合成

    private fun file(dir: File, name: String, gen: () -> ShortArray): File {
        val f = File(dir, name)
        if (!f.exists() || f.length() < 64) f.writeBytes(wav(gen()))
        return f
    }

    /** 8 ms 塑料"嗒"。 */
    private fun synthClick(): ShortArray {
        val n = (0.008f * SR).toInt()
        val rnd = Random(7)
        return ShortArray(n) { i ->
            val t = i.toFloat() / SR
            val env = exp(-t * 420f)
            val noise = (rnd.nextFloat() * 2f - 1f) * 0.55f
            val tone = sin(2.0 * PI * 3100.0 * t).toFloat() * 0.6f
            val tone2 = sin(2.0 * PI * 1650.0 * t).toFloat() * 0.25f
            ((noise + tone + tone2) * env * 0.62f * Short.MAX_VALUE).toInt()
                .coerceIn(-32768, 32767).toShort()
        }
    }

    /** 16 ms 棘轮：两段瞬态，间隔 6 ms。 */
    private fun synthDetent(): ShortArray {
        val n = (0.016f * SR).toInt()
        val rnd = Random(11)
        val out = ShortArray(n)
        for (i in 0 until n) {
            val t = i.toFloat() / SR
            var v = 0f
            // 第一下
            v += sin(2.0 * PI * 2600.0 * t).toFloat() * exp(-t * 700f) * 0.55f
            v += (rnd.nextFloat() * 2f - 1f) * exp(-t * 900f) * 0.35f
            // 第二下（4 ms 后）
            val t2 = t - 0.004f
            if (t2 >= 0f) {
                v += sin(2.0 * PI * 1800.0 * t2).toFloat() * exp(-t2 * 620f) * 0.5f
                v += (rnd.nextFloat() * 2f - 1f) * exp(-t2 * 800f) * 0.3f
            }
            out[i] = (v * 0.85f * Short.MAX_VALUE).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    /** 26 ms 拨杆到位：低频"咔"带一点木质共鸣。 */
    private fun synthClack(): ShortArray {
        val n = (0.026f * SR).toInt()
        val rnd = Random(19)
        return ShortArray(n) { i ->
            val t = i.toFloat() / SR
            val thump = sin(2.0 * PI * 620.0 * t).toFloat() * exp(-t * 180f) * 0.55f
            val wood = sin(2.0 * PI * 1320.0 * t).toFloat() * exp(-t * 320f) * 0.28f
            val noise = (rnd.nextFloat() * 2f - 1f) * exp(-t * 520f) * 0.4f
            ((thump + wood + noise) * 0.9f * Short.MAX_VALUE).toInt()
                .coerceIn(-32768, 32767).toShort()
        }
    }

    private fun wav(samples: ShortArray): ByteArray {
        val data = samples.size * 2
        val out = ByteArray(44 + data)
        fun put32(off: Int, v: Int) {
            out[off] = (v and 0xFF).toByte()
            out[off + 1] = (v shr 8 and 0xFF).toByte()
            out[off + 2] = (v shr 16 and 0xFF).toByte()
            out[off + 3] = (v shr 24 and 0xFF).toByte()
        }
        fun put16(off: Int, v: Int) {
            out[off] = (v and 0xFF).toByte()
            out[off + 1] = (v shr 8 and 0xFF).toByte()
        }
        "RIFF".forEachIndexed { i, c -> out[i] = c.code.toByte() }
        put32(4, 36 + data)
        "WAVE".forEachIndexed { i, c -> out[8 + i] = c.code.toByte() }
        "fmt ".forEachIndexed { i, c -> out[12 + i] = c.code.toByte() }
        put32(16, 16)
        put16(20, 1)          // PCM
        put16(22, 1)          // 单声道
        put32(24, SR)
        put32(28, SR * 2)
        put16(32, 2)
        put16(34, 16)
        "data".forEachIndexed { i, c -> out[36 + i] = c.code.toByte() }
        put32(40, data)
        for (i in samples.indices) put16(44 + i * 2, samples[i].toInt())
        return out
    }
}

/**
 * 一处调用的"手感"：声音 + 震动必须同一下，不能一个有反应一个没有。
 *
 * 之前各页面散着调 `Haptics.tick` 和 `ShutterSound.play`，漏一处就是"这个按钮
 * 好像不太灵"。现在统一从这里走，联动是结构上的，不靠自觉。
 */
object Feel {

    /** 普通点按：一声轻嗒 + 一下最轻的震动。 */
    fun tap(ctx: Context) {
        CamClick.click()
        Haptics.tick(ctx)
    }

    /** 档位：拨盘过了一格、焦段换了一颗。 */
    fun detent(ctx: Context) {
        CamClick.detent()
        Haptics.detent(ctx)
    }

    /** 开关/拨杆到位：比档位更实一点。 */
    fun toggle(ctx: Context) {
        CamClick.clack()
        Haptics.detent(ctx)
    }

    /** 快门：真机采样 + 一下重震（快门的机械回弹）。 */
    fun shutter(ctx: Context) {
        runCatching { ShutterSound.play(ctx) }
        Haptics.detent(ctx)
    }

    /** 定时器最后三秒的提示音。 */
    fun beep(ctx: Context, strong: Boolean = false) {
        if (strong) CamClick.clack(0.9f) else CamClick.detent(0.6f)
        Haptics.tick(ctx)
    }
}
