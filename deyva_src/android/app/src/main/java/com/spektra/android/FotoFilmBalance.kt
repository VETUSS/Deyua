package com.spektra.android

import android.graphics.Bitmap
import android.util.Base64
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 色彩前置阶段（r171.9.60）—— 上游曝光/镜头面板里的三样「进胶片之前」的光学环节：
 *
 *  1. **白平衡（色温 K + 色调）**：`web/src/color-controls.js` 的 `whiteBalanceGains` 原样冻结成
 *     101×11 查找表（2000–12000 K 步 100、色调 −100…+100 步 20，双线性插值），6504 K / 0 为 [1,1,1]。
 *     旧的「冷暖 / 色调」两根基数滑杆保留为最后的细调（与原宿主同一个 exp2 系数），四者相乘、
 *     归一到绿=1，写进宿主 450–452 槽（FOTUFILM_CONFIG_WHITE_BALANCE）。
 *  2. **光源照度（Source Illuminant）**：上游「光 presented to the film」的语义 —— 选片的片基原生灯
 *     （默认，不额外偏移）以外的光源，就模拟「胶片按原生灯平衡、却在这盏灯下拍」的偏色：把该光源的
 *     白平衡增益取倒数乘进去（例如钨丝灯 3200 K → 画面偏暖，再用色温 3200 K 即可中和）。
 *  3. **Wratten 吸收滤镜 14 支**：按 `LensFilter.swift` / `LensFilterCatalogue.swift` 的物理模型在
 *     build 期算好线性 sRGB 3×3 矩阵（转换滤镜：双染料密度牛顿解；截止/带通：logistic 透过率；
 *     D65 下 XYZ 对角透过 → sRGB；再乘 70% 测光补偿 Ty^-0.7，避免「装个红滤镜整幅黑掉」）。
 *     在客户端做逐像素线性光矩阵，紧挨柔光镜（同样在镜头前）之前。
 */
object FotoFilmBalance {

    const val KELVIN_MIN = 2000f
    const val KELVIN_MAX = 12000f
    const val KELVIN_NEUTRAL = 6504f
    const val TINT_MIN = -100f
    const val TINT_MAX = 100f

    /** 光源照度预设（id → 名称 / 开尔文）。[SCENE_NATIVE] = 片基原生灯，不附加偏色。 */
    const val SCENE_NATIVE = "native"
    const val SCENE_CUSTOM = "custom"
    val SCENE_CHOICES: List<Triple<String, String, Float>> = listOf(
        Triple(SCENE_NATIVE, "片基原生", 0f),
        Triple("d65", "日光 D65", 6504f),
        Triple("daylight5500", "日光 5500K", 5500f),
        Triple("tungsten3200", "钨丝灯", 3200f),
        Triple("incandescent", "白炽灯", 2856f),
        Triple(SCENE_CUSTOM, "自定义", 0f),
    )

    fun sceneLabel(id: String): String = SCENE_CHOICES.firstOrNull { it.first == id }?.second ?: "片基原生"

    /** 实际用于光源照度反算的开尔文：预设取表值，自定义取 sceneKelvin；原生返回 0。 */
    fun sceneKelvinOf(sceneLight: String, customKelvin: Float): Float = when (sceneLight) {
        SCENE_NATIVE, "" -> 0f
        SCENE_CUSTOM -> customKelvin.coerceIn(KELVIN_MIN, KELVIN_MAX)
        else -> SCENE_CHOICES.firstOrNull { it.first == sceneLight }?.third ?: 0f
    }

    // ---- Wratten 吸收滤镜（14 支）：线性 sRGB 3×3（行主序），已含测光补偿 ----
    class Filter(val id: String, val label: String, val note: String, val m: FloatArray)

    val FILTERS: List<Filter> = listOf(
        Filter("w85b", "85B", "日光→钨丝片", floatArrayOf(0.9641f, 0.1156f, 0.2536f, -0.0312f, 0.8277f, -0.0309f, -0.0072f, -0.0539f, 0.4154f)),
        Filter("w85", "85", "日光→3400K", floatArrayOf(0.9627f, 0.0992f, 0.2272f, -0.0264f, 0.8472f, -0.0272f, -0.0067f, -0.0490f, 0.4714f)),
        Filter("w80a", "80A", "钨丝→日光片", floatArrayOf(0.7931f, -0.0390f, -0.3498f, -0.0012f, 0.7964f, 0.0286f, 0.0153f, 0.0938f, 1.5416f)),
        Filter("w80b", "80B", "3400K→日光片", floatArrayOf(0.8078f, -0.0423f, -0.2987f, 0.0023f, 0.8245f, 0.0255f, 0.0127f, 0.0787f, 1.4477f)),
        Filter("w81a", "81A", "略暖", floatArrayOf(0.9853f, 0.0037f, 0.0195f, -0.0005f, 0.9828f, -0.0018f, -0.0008f, -0.0050f, 0.9435f)),
        Filter("w81ef", "81EF", "明显暖", floatArrayOf(0.9723f, 0.0231f, 0.0799f, -0.0049f, 0.9498f, -0.0082f, -0.0029f, -0.0191f, 0.8003f)),
        Filter("w82a", "82A", "略冷", floatArrayOf(0.9767f, -0.0033f, -0.0185f, 0.0004f, 0.9787f, 0.0016f, 0.0008f, 0.0048f, 1.0163f)),
        Filter("w82c", "82C", "明显冷", floatArrayOf(0.9584f, -0.0070f, -0.0437f, 0.0006f, 0.9621f, 0.0038f, 0.0018f, 0.0114f, 1.0522f)),
        Filter("w8", "#8 黄", "黑白反差", floatArrayOf(0.8207f, -0.0827f, 0.3515f, 0.0460f, 1.0043f, -0.0146f, -0.0208f, -0.1140f, 0.0768f)),
        Filter("w15", "#15 深黄", "黑白反差", floatArrayOf(0.9422f, 0.0628f, 0.4335f, -0.0038f, 0.9160f, -0.0371f, -0.0183f, -0.1140f, 0.0134f)),
        Filter("w21", "#21 橙", "黑白反差", floatArrayOf(1.1535f, 0.3165f, 0.5297f, -0.0928f, 0.7535f, -0.0732f, -0.0118f, -0.1005f, 0.0021f)),
        Filter("w25", "#25 红", "黑白反差", floatArrayOf(1.4747f, 0.7947f, 0.6640f, -0.2625f, 0.3629f, -0.1380f, 0.0029f, -0.0616f, 0.0042f)),
        Filter("w29", "#29 深红", "黑白反差", floatArrayOf(1.3397f, 0.7994f, 0.6003f, -0.2671f, 0.2103f, -0.1342f, 0.0062f, -0.0426f, 0.0047f)),
        Filter("w58", "#58 绿", "黑白反差", floatArrayOf(0.3050f, -0.2470f, 0.0812f, 0.0944f, 0.6971f, 0.0231f, -0.0149f, -0.0632f, 0.1489f)),
    )

    fun filter(id: String): Filter? = FILTERS.firstOrNull { it.id == id }

    private fun exp2(v: Float): Float = java.lang.Math.pow(2.0, v.toDouble()).toFloat()

    private val decodeLut = FloatArray(256) { i ->
        val c = i / 255f
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }
    private val lutN = 4096
    private val encodeLut = IntArray(lutN + 1) { i ->
        val v = i.toFloat() / lutN
        val e = if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f
        (e * 255f).roundToInt().coerceIn(0, 255)
    }
    private fun enc(lin: Float): Int = encodeLut[(lin.coerceIn(0f, 1f) * lutN).roundToInt().coerceIn(0, lutN)]

    /** 把一支 Wratten 滤镜作用在原图上；id 为 "none"/空 或矩阵恒等时返回 null（不动原图）。 */
    fun applyFilter(src: Bitmap, id: String): Bitmap? {
        val f = filter(id) ?: return null
        val w = src.width; val h = src.height
        if (w < 2 || h < 2) return null
        val m = f.m
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val rows = 64
        val buf = IntArray(w * minOf(rows, h))
        val obuf = IntArray(w * minOf(rows, h))
        var y0 = 0
        while (y0 < h) {
            val n = minOf(rows, h - y0)
            src.getPixels(buf, 0, w, 0, y0, w, n)
            var i = 0
            for (yy in 0 until n) {
                for (x in 0 until w) {
                    val c = buf[i]
                    val r = decodeLut[(c ushr 16) and 0xFF]
                    val g = decodeLut[(c ushr 8) and 0xFF]
                    val b = decodeLut[c and 0xFF]
                    val rr = m[0] * r + m[1] * g + m[2] * b
                    val gg = m[3] * r + m[4] * g + m[5] * b
                    val bb = m[6] * r + m[7] * g + m[8] * b
                    obuf[i] = (0xFF shl 24) or (enc(rr) shl 16) or (enc(gg) shl 8) or enc(bb)
                    i++
                }
            }
            out.setPixels(obuf, 0, w, 0, y0, w, n)
            y0 += n
        }
        return out
    }

    // ---- 开尔文白平衡查找表 ----
    private const val T_N = 101
    private const val TINT_N = 11
    private const val WB_B64 = "Nq/QPgAAgD96XDtAtNfSPgAAgD+2IVRA5P3UPgAAgD/6i3NAwSHXPgAAgD/nWI5AY0PZPgAAgD+udqpAt2LbPgAAgD++M9NAyH/dPgAAgD8AAABBpJrfPgAAgD8AAABBPbPhPgAAgD8AAABBqcnjPgAAgD8AAABB1d3lPgAAgD8AAABBhSbdPgAAgD9q/TFA/3HfPgAAgD+qqEdAIrvhPgAAgD9tlGJAFALkPgAAgD9IdoJAw0bmPgAAgD+rIJlAOonoPgAAgD95bLhAecnqPgAAgD8pcOZAhwftPgAAgD8AAABBZUPvPgAAgD8AAABBFH3xPgAAgD8AAABBm7TzPgAAgD8AAABBKw7pPgAAgD8E9ChATH/rPgAAgD8d9ztAM+7tPgAAgD+aKFNA9VrwPgAAgD9fFXBAkcXyPgAAgD8IlYpADC71PgAAgD9NNaNAYpT3PgAAgD8ZgcVAnPj5PgAAgD+sjvhAuVr8PgAAgD8AAABBwLr+PgAAgD8AAABBWYwAPwAAgD8AAABBHGn0PgAAgD9oZSBAbwL3PgAAgD+uJDFAt5n5PgAAgD+WP0VA+S78PgAAgD951V1AO8L+PgAAgD8MlnxAu6kAPwAAgD//E5JAYPEBPwAAgD+MfKxAAjgDPwAAgD9yg9FAqn0EPwAAgD8AAABBVcIFPwAAgD8AAABBBQYHPwAAgD8AAABBKzv/PgAAgD8MZBhAjv8APwAAgD/XNSdAnGACPwAAgD9bwDhAwMADPwAAgD+Q1k1AAiAFPwAAgD8Jq2dAVX4GPwAAgD9qBYRAxdsHPwAAgD/Q55hATzgJPwAAgD/c4LRA9JMKPwAAgD/fSNxAte4LPwAAgD8AAABBl0gNPwAAgD8AAABBZcQEPwAAgD+e9RBAxjwGPwAAgD9XIx5AX7QHPwAAgD+aii1ANCsJPwAAgD8WyT9AQaEKPwAAgD9FvFVAhRYMPwAAgD/bpXBACIsNPwAAgD/fNYlAyf4OPwAAgD+5B59AwnEQPwAAgD+MULxA9+MRPwAAgD83r+VAa1UTPwAAgD8AAABBfasJPwAAgD8+GApAPTsLPwAAgD9k3xVAaMoMPwAAgD97fCNA81gOPwAAgD+fZjNA5OYPPwAAgD/tQEZAOHQRPwAAgD8u8VxA8wATPwAAgD91xHhAEo0UPwAAgD9Y2Y1AmxgWPwAAgD9qbaRAgaMXPwAAgD+av8JA0y0ZPwAAgD97nu1AW1UOPwAAgD//xQNAY/0PPwAAgD8MWg5AAKURPwAAgD8wdRpAOEwTPwAAgD+scihABPMUPwAAgD+VzDhAb5kWPwAAgD82KkxAcT8YPwAAgD9vdmNACuUZPwAAgD83A4BAPIobPwAAgD/H7pFADC8dPwAAgD/RFalAdNMePwAAgD9DJ8hADsUSPwAAgD8C6/s/AoYUPwAAgD+MgQdAyEYWPwAAgD++VRJAbAcYPwAAgD/cuB5A4ccZPwAAgD/JBy1AM4gbPwAAgD91vj1AWkgdPwAAgD9yhlFAWwgfPwAAgD+oTWlALMggPwAAgD+2NoNA3IciPwAAgD+edpVAX0ckPwAAgD9bAa1AqfwWPwAAgD9sO/E/LdcYPwAAgD/NRQFA1rEaPwAAgD9RAwtAoowcPwAAgD/TDRZAimcePwAAgD/6rCJAl0IgPwAAgD8hPjFAwB0iPwAAgD84PkJAE/kjPwAAgD9xV1ZAfNQlPwAAgD9geG5ACbAnPwAAgD/3/IVAuospPwAAgD8JcZhA8P4aPwAAgD/VaOc/j/McPwAAgD9ULfc/ougePwAAgD8+ZQRALN4gPwAAgD9FTA5AL9QiPwAAgD9tgxlApcokPwAAgD+CUiZAi8EmPwAAgD/wFjVA6rgoPwAAgD8yTUZAxLAqPwAAgD/jnlpACqksPwAAgD/F+HJAz6EuPwAAgD/OV4hAXc8ePwAAgD8KXt4/WN4gPwAAgD/Qyew/Hu4iPwAAgD8Zy/w/uv4kPwAAgD84VAdAKRAnPwAAgD/9XBFAcCIpPwAAgD+FtxxAizUrPwAAgD8HqylAe0ktPwAAgD9slDhAQ14vPwAAgD/x7klA4HMxPwAAgD/3YV5AWYozPwAAgD9I1nZAem8iPwAAgD/9CtY/HZkkPwAAgD/2SOM/98MmPwAAgD/05PE/EvAoPwAAgD8IDAFAbB0rPwAAgD9PFApABUwtPwAAgD8ENxRA4XsvPwAAgD9Aqx9A/KwxPwAAgD+htyxAWt8zPwAAgD93tztA/xI2PwAAgD8NJE1A7Ec4PwAAgD8BoWFAy+ElPwAAgD9SXs4/USYoPwAAgD/Rkto/gmwqPwAAgD859+c/ZrQsPwAAgD8ouvY///0uPwAAgD8eigNAUEkxPwAAgD+HpQxAWpYzPwAAgD9+2hZAH+U1PwAAgD9CXyJAnDU4PwAAgD8JeS9A2oc6PwAAgD9sgT5A2ts8PwAAgD9m7k9AySkpPwAAgD8ORsc/GIkrPwAAgD8ukNI/k+otPwAAgD+/494/P04wPwAAgD8wZ+w/IbQyPwAAgD9gSPs/Nxw1PwAAgD+13wVAiYY3PwAAgD9pCA9AGvM5PwAAgD+TSBlA6GE8PwAAgD+B1SRA/tI+PwAAgD+f8jFAW0ZBPwAAgD8790BAZEksPwAAgD/OtMA/YsMuPwAAgD87L8s/GUAxPwAAgD+2ktY/hL8zPwAAgD8p/+I/rEE2PwAAgD9HmvA/lcY4PwAAgD+Ukf8/Sk47PwAAgD/jDQhAxdg9PwAAgD8ZPhFAFGZAPwAAgD/XghtANvZCPwAAgD/nDydALolFPwAAgD/vJjRAIkIvPwAAgD9Fn7o/xdYxPwAAgD+jYMQ/qm40PwAAgD+2784/2Qk3PwAAgD8YZ9o/Wag5PwAAgD/65eY/MUo8PwAAgD+mkfQ/Zu8+PwAAgD8uywFA/pdBPwAAgD8IFQpAA0REPwAAgD8URxNAePNGPwAAgD+ciR1AY6ZJPwAAgD/jDilAXRYyPwAAgD+H+bQ/dcU0PwAAgD9+Fb4/a3g3PwAAgD/i58c/RC86PwAAgD/2htI/Deo8PwAAgD/ZDN4/z6g/PwAAgD8nmOo/imtCPwAAgD8yTfg/UjJFPwAAgD/NqwNAKP1HPwAAgD/D9QtAFcxKPwAAgD9FJBVAKJ9NPwAAgD9oXh9AOcg0PwAAgD/ZuK8/iJE3PwAAgD+DQLg/UF86PwAAgD+easE/ozE9PwAAgD8BSss/iwhAPwAAgD+V9NU/EeRCPwAAgD/Ug+E/QMRFPwAAgD/GFe4/J6lIPwAAgD/dzfs/zZJLPwAAgD8kawVAOoFOPwAAgD/vsA1Ai3RRPwAAgD8V1xZAq1k3PwAAgD/Y06o/1zw6PwAAgD8I1rI/LSU9PwAAgD+Aabs/thJAPwAAgD9SnsQ/ewVDPwAAgD/lhs4/lP1FPwAAgD+xONk/A/tIPwAAgD+UzOQ/5/1LPwAAgD+yX/E/QQZPPwAAgD+TFP8/LBRSPwAAgD8fCgdApidVPwAAgD/lRw9ARdI5PwAAgD9tN6Y/3s08PwAAgD+Xwq0/Qc8/PwAAgD+S0LU/d9ZCPwAAgD8Ab74/nuNFPwAAgD/Ircc/t/ZIPwAAgD/dntE/3w9MPwAAgD9KV9w/LC9PPwAAgD9t7+c/oVRSPwAAgD/Bg/Q/X4BVPwAAgD/5GgFAcbJYPwAAgD/VlghAryo9PwAAgD/qxqA/gxVAPwAAgD/nG6g/GAVDPwAAgD/Z8K8/ZflFPwAAgD9UU7g/jfJIPwAAgD/fUsE/ifBLPwAAgD9bAcs/b/NOPwAAgD99c9U/T/tRPwAAgD9yweA/JwhVPwAAgD93B+0/ChpYPwAAgD/QZvo/CjFbPwAAgD+VgwRAZKxAPwAAgD/3UJw/hoRDPwAAgD8Qd6M/YmBGPwAAgD+kGqs/8j9JPwAAgD8GSbM/TCNMPwAAgD96Ebw/bApPPwAAgD/MhcU/XfVRPwAAgD9gus8/LuRUPwAAgD/7xto/4NZXPwAAgD/Ex+Y/fM1aPwAAgD+e3fM/A8hdPwAAgD/gFwFAXDVEPwAAgD8ptpg/mP5GPwAAgD9Er58/xMpJPwAAgD+4Iqc/15lMPwAAgD+FHa8/52tPPwAAgD+Vrrc/7UBSPwAAgD8y58A/8RhVPwAAgD8r28o/+PNXPwAAgD/oodU/BtJaPwAAgD+cVuE/IrNdPwAAgD98Ge4/UJdgPwAAgD+yEPw/jKlHPwAAgD9jxZU/oGtKPwAAgD+DkZw/HjBNPwAAgD8H1KM/EvdPPwAAgD+Emas/ecBSPwAAgD9U8LM/WoxVPwAAgD/36Lw/tVpYPwAAgD+ElsY/iStbPwAAgD9ZD9E/6P5dPwAAgD9sbdw/x9RgPwAAgD+Iz+g/M61jPwAAgD8qWvY/c+VKPwAAgD/oVpM/vqxNPwAAgD/G85k/XHZQPwAAgD84AqE/TkJTPwAAgD8Djqg/mhBWPwAAgD/FpLA/RuFYPwAAgD/eVbk/SbRbPwAAgD9ls8I/tYlePwAAgD8k0sw/hWFhPwAAgD9uytc/vztkPwAAgD/fuOM/ZxhnPwAAgD9Kv/A/YcdNPwAAgD9+SZE/yqNQPwAAgD+wspc/44JTPwAAgD9Yh54/tGRWPwAAgD9h0qU/QElZPwAAgD8/oK0/jDBcPwAAgD8i/7U/lhpfPwAAgD94/74/ZAdiPwAAgD8+tMg///ZkPwAAgD9xM9M/ZOlnPwAAgD/8lt4/mt5qPwAAgD8K/eo/ICxQPwAAgD+Kio8/lzBTPwAAgD/xt5U/uDhWPwAAgD8XSZw/okRZPwAAgD/NR6M/P1RcPwAAgD8dv6o/q2dfPwAAgD+gu7I/3n5iPwAAgD/OS7s/55llPwAAgD8ngMQ/zLhoPwAAgD8AbM4/kNtrPwAAgD9vJdk/PwJvPwAAgD+txuQ/Y/FRPwAAgD+hGo4/vzJVPwAAgD8Y/pM/r3lYPwAAgD95O5o/RMZbPwAAgD8c26A/kBhfPwAAgD9I5qc/mXBiPwAAgD+VZ68/c85lPwAAgD8Ea7c/KTJpPwAAgD9B/r8/05tsPwAAgD8CMck/fAtwPwAAgD84FdM/NYFzPwAAgD/jv90/OABTPwAAgD9AEY0/O5JWPwAAgD+Rk5I/+yxaPwAAgD8DY5g/kNBdPwAAgD8Php4/IX1hPwAAgD8DBKU/zzJlPwAAgD/35Ks/tPFoPwAAgD8JMrM/+blsPwAAgD+A9bo/wotwPwAAgD/1OsM/MGd0PwAAgD+bD8w/Z0x4PwAAgD+AgtU/Ol9TPwAAgD9Clow/SU5XPwAAgD8ClJE/uEpbPwAAgD+wzpY/zFRfPwAAgD/LSpw/xGxjPwAAgD8rDaI/8JJnPwAAgD9HG6g/mcdrPwAAgD8Ue64/BwtwPwAAgD8tM7U/iF10PwAAgD/+Srw/dL94PwAAgD/LysM/GDF9PwAAgD+Vu8s/jPFUPwAAgD/2Foo/qvlYPwAAgD+j244/OhBdPwAAgD8u2JM/fDVhPwAAgD9uEJk/zmllPwAAgD+yiJ4/fq1pPwAAgD+2RaQ/4gBuPwAAgD+wTKo/TmRyPwAAgD9Ro7A/Gth2PwAAgD/yT7c/o1x7PwAAgD+aWb4/TvJ/PwAAgD8RyMU/KX1WPwAAgD+qpYc/r5taPwAAgD8EOIw/k8lePwAAgD/w/ZA/JgdjPwAAgD/o+pU/x1RnPwAAgD+7Mps/yrJrPwAAgD+SqaA/lSFwPwAAgD8EZKY/g6F0PwAAgD8TZ6w//TJ5PwAAgD9EuLI/adZ9PwAAgD+0Xbk/GEaBPwAAgD8nXsA/qvdXPwAAgD+4UoU//CtcPwAAgD9Itok/kXBgPwAAgD+eSY4/1sVkPwAAgD/ND5M/JSxpPwAAgD8yDJg/56NtPwAAgD+KQp0/ey1yPwAAgD/btqI/W8l2PwAAgD+Kbag/7Hd7PwAAgD93a64/1ByAPwAAgD/5tbQ/foeCPwAAgD/hUrs/CGJZPwAAgD/oG4M/fatdPwAAgD8GVIc/MAZiPwAAgD9quIs/fnJmPwAAgD/qS5A/2PBqPwAAgD+CEZU/r4FvPwAAgD+CDJo/cSV0PwAAgD95QJ8/ndx4PwAAgD9EsaQ/o6d9PwAAgD9BY6o/g0OBPwAAgD8KW7A/qL2DPwAAgD/PnbY/1LtaPwAAgD+pAYE/ERpfPwAAgD8BEYU/dIpjPwAAgD9+SYk/cQ1oPwAAgD+irY0/f6NsPwAAgD8kQJI/EE1xPwAAgD/oA5c/rgp2PwAAgD8v/Js/ztx6PwAAgD9iLKE/CMR/PwAAgD8+mKY/a2CCPwAAgD/tQ6w/6OmEPwAAgD/4M7I/HglcPwAAgD93+n0/LHtgPwAAgD8G54I/RwBlPwAAgD8y94Y/75hpPwAAgD/9L4s/okVuPwAAgD/dk48/5gZzPwAAgD9kJZQ/RN13PwAAgD9m55g/RMl8PwAAgD8O3Z0/veWAPwAAgD+iCaM/Q3KDPwAAgD/YcKg/fgqGPwAAgD+XFq4//EhdPwAAgD9PH3o/Mc5hPwAAgD+N1oA/XWdmPwAAgD9UwYQ/BRVrPwAAgD/90Yg/p9dvPwAAgD+9Co0/5a90PwAAgD/xbZE/SZ55PwAAgD8Z/pU/XqN+PwAAgD8Pvpo/7d+BPwAAgD+9sJ8/MHqEPwAAgD9u2aQ/xyCHPwAAgD+eO6o/3nlePwAAgD9ZdnY/ARJjPwAAgD8Dwn0/Cb9nPwAAgD9jqII/d4FsPwAAgD8gk4Y/6FlxPwAAgD81o4o/9Eh2PwAAgD/E2o4/Pk97PwAAgD8XPJM/szaAPwAAgD+hyZc/CtKCPwAAgD8Yhpw/BHqFPwAAgD9hdKE/+S6IPwAAgD+Rl6Y/7J5fPwAAgD/P9XI/aklkPwAAgD/ZA3o/owlpPwAAgD9YqIA/NOBtPwAAgD/Zb4Q/xs1yPwAAgD8+Wog/89J3PwAAgD91aYw/cPB8PwAAgD+Mn5A/dxOBPwAAgD+2/pQ/jbuDPwAAgD9ciZk/43CGPwAAgD8VQp4/1DOJPwAAgD+vK6M/T7hgPwAAgD/gm28/gXRlPwAAgD8wcHY/WUdqPwAAgD+Hf30/ezFvPwAAgD9zZoI/jzN0PwAAgD/PLYY/R055PwAAgD+RF4o/VIJ+PwAAgD+IJY4/QuiBPwAAgD/RWZI/xZyEPwAAgD+AtpY/H1+HPwAAgD/uPZs/wC+KPwAAgD+Y8p8/msZhPwAAgD/OZmw/BZRmPwAAgD8dBXM/8HhrPwAAgD/n2nk/FXZwPwAAgD97dYA/H4x1PwAAgD8sHIQ/xLt6PwAAgD8L44c/6gKAPwAAgD/Qy4s/i7WCPwAAgD9X2I8/LXaFPwAAgD9/CpQ/RUWIPwAAgD9uZJg/PiOLPwAAgD9a6Jw/8MtiPwAAgD+VT2k/y6lnPwAAgD8EvG8//Z9sPwAAgD/XXHY/Ra9xPwAAgD+WNH0/Wdh2PwAAgD/+IoI/Bxx8PwAAgD/4yYU/jr2APwAAgD/BkIk/NnuDPwAAgD/9eI0/cUeGPwAAgD93hJE/sSKJPwAAgD8YtZU/cw2MPwAAgD/gDJo/vcZjPwAAgD88W2Y/rrRoPwAAgD+PmGw/vrttPwAAgD91B3M/xNxyPwAAgD8bqnk/ghh4PwAAgD+RQYA/zG99PwAAgD+NyoM/wHGBPwAAgD9wcYc/QzqEPwAAgD+9N4s/5RGHPwAAgD8PH48/HvmJPwAAgD8gKZM/d/CMPwAAgD/BV5c/AblkPwAAgD+pgmM/SrZpPwAAgD9QlGk/lM1uPwAAgD/k1G8/of9zPwAAgD+CRnY/SE15PwAAgD9163w/a7d+PwAAgD8Y44E/eR+CPwAAgD+obIU/ZPKEPwAAgD/HE4k/9tSHPwAAgD/y2Yw/tMeKPwAAgD/BwJA/J8uNPwAAgD/SyZQ/dJ5lPwAAgD/v0mA/UatqPwAAgD+VuWY//9JvPwAAgD+ZzGw/WRZ1PwAAgD//DXM/PnZ6PwAAgD/Mf3k/m/N/PwAAgD8iEoA/sceCPwAAgD/pfoM/RqWFPwAAgD92B4c/F5OIPwAAgD8nrYo/qpGLPwAAgD9icY4/mKGOPwAAgD+2VZI/Tn5mPwAAgD/KNV4/wZlrPwAAgD+A9WM/3tBwPwAAgD9W32k/ciR2PwAAgD8j9W8/cJV7PwAAgD/UOHY/ZJKAPwAAgD+NrHw/wWmDPwAAgD80qYE/VFGGPwAAgD9hFoU/p0mJPwAAgD8In4g/UFOMPwAAgD95RIw/6G6PPwAAgD8dCJA/eVVnPwAAgD8etFs/Pn9sPwAAgD/tTmE/V8VxPwAAgD/JEWc/xCh3PwAAgD9u/mw/cqp8PwAAgD+lFnM/syWBPwAAgD9fXHk/VAaEPwAAgD+c0X8/sPeGPwAAgD8/PIM/UvqJPwAAgD+iqYY/1w6NPwAAgD8zMoo/4jWQPwAAgD89140/EyJoPwAAgD9GVFk/IVptPwAAgD/Cyl4/Z69yPwAAgD9EZ2Q/zSJ4PwAAgD91K2o/YbV9PwAAgD/6GHA/FrSBPwAAgD+IMXY/Jp6EPwAAgD8Jd3w/b5mHPwAAgD+1dYE/laaKPwAAgD9oyIQ/MsaNPwAAgD+pNIg/9fiQPwAAgD+xu4s/FOpoPwAAgD86A1c/lC9uPwAAgD/aWFw/AZNzPwAAgD/V0mE/aBV5PwAAgD+Wcmc/x7d+PwAAgD+kOW0/oT2CPwAAgD+4KXM/eDCFPwAAgD93RHk/DzWIPwAAgD+ui38/BUyLPwAAgD+zAIM/9nWOPwAAgD/MU4Y/oLORPwAAgD80wIk/aqlpPwAAgD9azVQ/PvxuPwAAgD8uA1o/w210PwAAgD+bW18/Bv95PwAAgD8P2GQ/GLF/PwAAgD/1eWo/mcKCPwAAgD/XQnA/PL6FPwAAgD9CNHY/F8yIPwAAgD/xT3w/1eyLPwAAgD/US4E/KSGPPwAAgD+fhoQ/yWmSPwAAgD9j2Yc/5GVqPwAAgD80oVI/PsVvPwAAgD9Lulc/70N1PwAAgD+Q9Fw/KeN6PwAAgD9dUWI/+lGAPwAAgD/m0Wc/x0ODPwAAgD+ud20/n0eGPwAAgD8uRHM/IF6JPwAAgD8COXk/A4iMPwAAgD/RV38//MWPPwAAgD8o0YI/yRiTPwAAgD8tDYY/hhhrPwAAgD9Jk1A/jIRwPwAAgD+kj1U/rhB2PwAAgD+uq1o/D757PwAAgD+k6F8/88aAPwAAgD/ER2U/sMCDPwAAgD9kymo/7syGPwAAgD/0cXA/VuyJPwAAgD/NP3Y/oh+NPwAAgD+SNXw/j2eQPwAAgD9vKoE/7MSTPwAAgD+3T4Q/wMRrPwAAgD84mU4/Hj1xPwAAgD8zelM/VtZ2PwAAgD+BeVg/kpF8PwAAgD8+mF0/CTiBPwAAgD+x12I/izmEPwAAgD8EOWg/BE6HPwAAgD99vW0/HnaKPwAAgD+HZnM/oLKNPwAAgD+ENXk/TASRPwAAgD8DLH8//2uUPwAAgD/NpYI/r25sPwAAgD/lpkw/cPJxPwAAgD+1b1E/vZd3PwAAgD+9VVY/vl99PwAAgD8LWls/2qWBPwAAgD+pfWA/f66EPwAAgD/bwWU/fcqHPwAAgD/DJ2s/jvqKPwAAgD+zsHA/eT+OPwAAgD8LXnY/EpqRPwAAgD8yMXw/KwuVPwAAgD/QFYE/nw5tPwAAgD/50ko/Np5yPwAAgD+xgk8/CVB4PwAAgD9kTlQ/UyV+PwAAgD8aN1k/tQ+CPwAAgD/LPV4/0h+FPwAAgD+aY2M/ukOIPwAAgD+hqWg/NHyLPwAAgD8mEW4/CsqOPwAAgD9Qm3M/FS6SPwAAgD+CSXk/MamVPwAAgD8iHX8/I6ttPwAAgD/XCUk/60VzPwAAgD+zok0/nAN5PwAAgD91VlI/deV+PwAAgD8VJlc/aHaCPwAAgD+EElw/kY2FPwAAgD/KHGE/97iIPwAAgD/+RWY/V/mLPwAAgD85j2s/k0+PPwAAgD+5+XA/frySPwAAgD+rhnY/DUGWPwAAgD9dN3w/WUJuPwAAgD8TUUc/DOhzPwAAgD8d1Es/TrF5PwAAgD8DcVA/aJ9/PwAAgD+5KFU/6dmCPwAAgD8a/Fk/9veFPwAAgD8s7F4/pyqJPwAAgD/u+WM/znKMPwAAgD9xJmk/PtGPPwAAgD/Fcm4/5UaTPwAAgD8d4HM/rdSWPwAAgD/Cb3k/lNFuPwAAgD9DsEU/YIJ0PwAAgD/rHEo/c1d6PwAAgD9wok4/ESmAPwAAgD+dQVM/8jmDPwAAgD9g+1c/G1+GPwAAgD+R0Fw/WpmJPwAAgD8zwmE/gumMPwAAgD860WY/f1CQPwAAgD+i/ms/Nc+TPwAAgD+hS3E/oWaXPwAAgD86uXY/XGJvPwAAgD80C0Q/BR11PwAAgD+4ZUg/evx6PwAAgD9X2Ew/FoGAPwAAgD/TY1E/yZeDPwAAgD8LCVY/G8OGPwAAgD/HyFo/3QOKPwAAgD/7o18/61qNPwAAgD+Ym2Q/MsmQPwAAgD+TsGk/pU+UPwAAgD8E5G4/Ru+XPwAAgD/sNnQ/2OxvPwAAgD90eUI/XrF1PwAAgD/TwUY/UJt7PwAAgD9/IUs/D9aAPwAAgD83mU8/n/KDPwAAgD/GKVQ/KiSHPwAAgD/101g/iWuKPwAAgD+qmF0/msmNPwAAgD/CeGI/UD+RPwAAgD84dWc/os2UPwAAgD/1jmw/onWYPwAAgD8Hx3E/l3BwPwAAgD/D+0A/Hz92PwAAgD+UMUU/szN8PwAAgD/mfUk/5CeBPwAAgD9k4U0/dUqEPwAAgD/XXFI/ZYKHPwAAgD/+8FY/i9CKPwAAgD+nnls/0jWOPwAAgD+wZmA/MLORPwAAgD/8SWU/rUmVPwAAgD93SWo/VfqYPwAAgD8IZm8/q+5wPwAAgD8gjz8/NMd2PwAAgD9nskM/aMZ8PwAAgD9R60c/63aBPwAAgD+dOkw/hp+EPwAAgD/xoFA/5N2HPwAAgD8LH1U/4DKLPwAAgD+ttVk/cJ+OPwAAgD+rZV4/liSSPwAAgD/VL2M/U8OVPwAAgD8DFWg/zHyZPwAAgD8aFm0/625xPwAAgD+2HD4/P1B3PwAAgD9bMUI/xVh9PwAAgD8PW0Y/CcWBPwAAgD+Dmko/3vKEPwAAgD9X8E4/wDaIPwAAgD9OXVM/nZGLPwAAgD8g4lc/XQSPPwAAgD98f1w/FpCSPwAAgD9MNmE/zDWWPwAAgD9IB2Y/pvaZPwAAgD9c82o/u+VxPwAAgD/KxTw/g9B3PwAAgD+fyUA/HON9PwAAgD/L4UQ/jg+CPwAAgD/6Dkk/G0OFPwAAgD/NUU0/FY2IPwAAgD/hqlE/ae6LPwAAgD/0GlY/GGiPPwAAgD++olo/KvuSPwAAgD/yQl8/tqiWPwAAgD9c/GM/8XGaPwAAgD/lz2g/klpyPwAAgD8XdTs/Uk54PwAAgD+baT8/gWp+PwAAgD/gcUM/UliCPwAAgD9+jkc/R5GFPwAAgD8CwEs/AeGIPwAAgD8jB1A/dkiMPwAAgD9+ZFQ/psiPPwAAgD/A2Fg/pWKTPwAAgD+fZF0/lReXPwAAgD/SCGI/rOiaPwAAgD8+xmY/EM9yPwAAgD/ZJTo/HMt4PwAAgD9VDT4/CfB+PwAAgD8HCEI/w5+CPwAAgD+MFkY/od2FPwAAgD9zOUo/mzKJPwAAgD9WcU4/nZ+MPwAAgD/gvlI/ryWQPwAAgD+wIlc/8sWTPwAAgD97nVs/hYGXPwAAgD/lL2A/qFmbPwAAgD/J2mQ/djpzPwAAgD8k8Tg/ez95PwAAgD8uyTw/+m1/PwAAgD/Xs0A/1eOCPwAAgD+fsUQ/LSeGPwAAgD8cw0g/94GJPwAAgD/Y6Ew/MPWMPwAAgD+AI1E/7IGQPwAAgD+Uc1U/RSmUPwAAgD/X2Vk/ceyXPwAAgD/lVl4/psybPwAAgD9w62I/7aRzPwAAgD+Cvzc/VLJ5PwAAgD/PiTs/0ul/PwAAgD84Zj8/iCaDPwAAgD82VUM/926GPwAAgD9BV0c/Lc+JPwAAgD/9bEs/MkiNPwAAgD/zlk8/HNuQPwAAgD+t1VM/BYmUPwAAgD/dKVg/N1OYPwAAgD8flFw/6TqcPwAAgD8WFWE/+w90PwAAgD8ujDY/ESV6PwAAgD9LSzo/VDKAPwAAgD8RHD4/RmiDPwAAgD/5/kE/RLWGPwAAgD9/9EU/UBqKPwAAgD8+/Uk/epiNPwAAgD+3GU4/0jCRPwAAgD94SlI/juSUPwAAgD8nkFY/37SYPwAAgD9T61o/H6OcPwAAgD+sXF8/4XN0PwAAgD/fbTU/EpF6PwAAgD8TIDk/qmyAPwAAgD9v4zw/OKeDPwAAgD9luEA/JPmGPwAAgD9xn0Q/c2OKPwAAgD8bmUg/OeeNPwAAgD/npUw/joWRPwAAgD9txlA/rT+VPwAAgD8j+1Q/0xaZPwAAgD+5RFk/XQydPwAAgD+6o10/Rtd0PwAAgD9cUTQ/C/x6PwAAgD9R+Dc/LqaAPwAAgD/6rzs/BeWDPwAAgD/UeD8/iDuHPwAAgD9UU0M/t6qKPwAAgD/9P0c/pDOOPwAAgD9JP0s/f9eRPwAAgD+6UU8/e5eVPwAAgD/kd1M/4nSZPwAAgD9Pslc/FXGdPwAAgD+eAVw/7jR1PwAAgD+ARTM/kmF7PwAAgD8Z4DY/KN2APwAAgD/8ijo/fyCEPwAAgD+JRj4/zXuHPwAAgD8yE0I/G/CKPwAAgD938UU/iX6OPwAAgD/W4Uk/PyiSPwAAgD/D5E0/gO6VPwAAgD/P+lE/ntKZPwAAgD98JFY/+9WdPwAAgD9cYlo/v5R1PwAAgD9kMzI/Wch7PwAAgD+WxDU/OhSBPwAAgD+9ZTk/fVuEPwAAgD89Fz0/8LqHPwAAgD962UA/qzOLPwAAgD//rEQ/xcaOPwAAgD8pkkg/eHWSPwAAgD+HiUw/A0GWPwAAgD+ck1A/wSqaPwAAgD/fsFQ/GjSePwAAgD/f4Vg/Cux1PwAAgD9OOjE/XSd8PwAAgD9dvzQ/4keBPwAAgD/gUzg/kJOEPwAAgD88+Ds/yPeHPwAAgD/jrD8/lXWLPwAAgD89ckM/KA6PPwAAgD+1SEc/tcKSPwAAgD/VMEs/f5SWPwAAgD8FK08/9YSaPwAAgD/KN1M/gJWePwAAgD+sV1c/6EZ2PwAAgD+0NjA/4oh8PwAAgD8wszM/KHyBPwAAgD/WPjc/l8uEPwAAgD8D2jo/xTOIPwAAgD8whT4/yLWLPwAAgD++QEI/0lKPPwAAgD8ZDUY/HAyTPwAAgD+06kk/9+KWPwAAgD8K2k0/xdiaPwAAgD+U21E/CO+ePwAAgD/R71U/b5t2PwAAgD+MRS8/heR8PwAAgD+9tzI/xa2BPwAAgD+sODY/QQGFPwAAgD/QyDk/wW2IPwAAgD91aD0/ZfSLPwAAgD8cGEE/YZaPPwAAgD8c2EQ/91STPwAAgD/lqEg/gTGXPwAAgD/4ikw/XC2bPwAAgD+yflA/HUqfPwAAgD+jhFQ/Xe52PwAAgD97WS4/UD59PwAAgD/7wTE/VN6BPwAAgD/rODU/uDWFPwAAgD+mvjg/bKaIPwAAgD+TUzw/iTGMPwAAgD8N+D8/TNiPPwAAgD+ErEM//puTPwAAgD9acUc/932XPwAAgD/7Rks/rH+bPwAAgD/eLU8/qqKfPwAAgD92JlM/c0B3PwAAgD+Tby0/4JZ9PwAAgD97zzA/GA6CPwAAgD+GPTQ/LmmFPwAAgD8Tujc/yt2IPwAAgD9+RTs/G22MPwAAgD8k4D4/WBiQPwAAgD9sikI/zeCTPwAAgD+5REY/4ceXPwAAgD92D0o/Bc+bPwAAgD8K600/0fefPwAAgD/111E/dI53PwAAgD9ikSw/jet9PwAAgD/+5y8/9zuCPwAAgD9wTDM/3pqFPwAAgD8AvzY/lBOJPwAAgD8eQDo/P6eMPwAAgD8M0D0/JFeQPwAAgD87b0E/miSUPwAAgD8MHkU/BBGYPwAAgD/h3Eg/5B2cPwAAgD8trEw/1EygPwAAgD9IjFA/yNx3PwAAgD+lsis/EEB+PwAAgD9xAS8/hmmCPwAAgD/LXTI/78uFPwAAgD8JyDU/XEiJPwAAgD+AQDk/BeCMPwAAgD+Jxzw/LpSQPwAAgD9/XUA/JmaUPwAAgD/EAkQ/ZleYPwAAgD/Gt0c/dGmcPwAAgD/XfEs/552gPwAAgD9tUk8/DiZ4PwAAgD+E4io/3o9+PwAAgD8pKC4/6ZSCPwAAgD8KezE/E/uFPwAAgD9+2zQ/g3uJPwAAgD/FSTg/fReNPwAAgD9Ixjs/Q9CQPwAAgD9aUT8/MaeUPwAAgD9W60I/xJ2YPwAAgD+blEY/grWcPwAAgD+STUo/FfCgPwAAgD+aFk4/0294PwAAgD/mECo/pN9+PwAAgD/sTi0/BsCCPwAAgD/0mTA/mymGPwAAgD868jM/uK2JPwAAgD8jWDc/nU2NPwAAgD/zyzo/jQqRPwAAgD8KTj4/8+WUPwAAgD/C3kE/T+GYPwAAgD9xfkU/Jf6cPwAAgD92LUk/Lz6hPwAAgD857Ew/Jrh4PwAAgD9IQyk/0S1/PwAAgD8veiw/O+qCPwAAgD/ZvS8/IVeGPwAAgD+BDjM/yt6JPwAAgD+NbDY/coKNPwAAgD9J2Dk/bkORPwAAgD8BUj0/JSOVPwAAgD8O2kA/FSOZPwAAgD/JcEQ/2kSdPwAAgD+QFkg/I4qhPwAAgD/Iy0s/qft4PwAAgD/Hgyg/ind/PwAAgD8nsis/aRKDPwAAgD/87C4/3YKGPwAAgD+QNDI/Wg6KPwAAgD8wiTU/H7aNPwAAgD8l6zg/hnuRPwAAgD/DWjw//F+VPwAAgD9Y2D8/BGWZPwAAgD9EZEM/RYydPwAAgD/R/kY/cNehPwAAgD9pqEo/okF5PwAAgD9GvSc/7MJ/PwAAgD+N5So/AzuDPwAAgD8ZGi4/ka6GPwAAgD8sWzE/Wj2KPwAAgD8WqTQ/m+iNPwAAgD8iBDg/u7GRPwAAgD+kbDs/KpqVPwAAgD/h4j4/baOZPwAAgD85Z0I/MM+dPwAAgD/++UU/Lx+iPwAAgD+Dm0k/3oR5PwAAgD+Y/iY/2AWAPwAAgD9uICo/VGKDPwAAgD9VTi0/A9mGPwAAgD+HiDA/ImuKPwAAgD9fzzM/9xmOPwAAgD8gIzc/6eaRPwAAgD8ThDo/aNOVPwAAgD+J8j0/BeGZPwAAgD/TbkE/bxGePwAAgD9M+UQ/a2aiPwAAgD9Bkkg/BsV5PwAAgD/MSCY/syiAPwAAgD+dYyk/MYiDPwAAgD9Diiw/FQKHPwAAgD/+vC8/qJeKPwAAgD8X/DI/MUqOPwAAgD/ZRzY/FxuSPwAAgD+MoDk/2QuWPwAAgD92Bj0/BR6aPwAAgD/2eUA/UVOePwAAgD9S+0M/jq2iPwAAgD/fikc/2wV6PwAAgD/OkCU/ukuAPwAAgD8Ipig/9a2DPwAAgD/kxis/yyqHPwAAgD+v8y4/ecOKPwAAgD+pLDI/VXmOPwAAgD8ecjU/xk2SPwAAgD9NxDg/TEKWPwAAgD+GIzw/gliaPwAAgD8akD8/HJKePwAAgD9LCkM/7/CiPwAAgD+FkkY/i0J6PwAAgD9B5SQ/zmyAPwAAgD+X8yc/9tGDPwAAgD9aDSs/81GHPwAAgD/NMi4/A+6KPwAAgD8vZDE/hqeOPwAAgD/EoTQ/23+SPwAAgD/b6zc/kniWPwAAgD+1Qjs/RZOaPwAAgD+gpj4/vdGePwAAgD/nF0I/wTWjPwAAgD/klkU/Z316PwAAgD+OPiQ/8YyAPwAAgD8NRic/B/WDPwAAgD+/WCo/JniHPwAAgD/kdi0/kReLPwAAgD+/oDA/qtSOPwAAgD+P1jM/4bCSPwAAgD+WGDc/wq2WPwAAgD8hZzo/88yaPwAAgD9uwj0/NBCfPwAAgD/bKkE/anmjPwAAgD+noEQ/OLl6PwAAgD8KlSM/Vq2APwAAgD8hlyY/ERiEPwAAgD9DpCk/B56HPwAAgD+kvCw/eUCLPwAAgD+V4C8/zQCPPwAAgD9MEDM/deCSPwAAgD8VTDY/B+GWPwAAgD8mlDk/JwSbPwAAgD/G6Dw/o0ufPwAAgD9QSkA/XbmjPwAAgD8HuUM/sPJ6PwAAgD958iI/l8yAPwAAgD/C7iU/BDqEPwAAgD/k9Sg/2sKHPwAAgD8kCCw/ZGiLPwAAgD+3JS8/CSyPPwAAgD/YTjI/QQ+TPwAAgD/XgzU/ohOXPwAAgD/sxDg/2DqbPwAAgD9lEjw/toafPwAAgD97bD8/I/mjPwAAgD9+00I/WiZ7PwAAgD9NYCI/M+mAPwAAgD+YVCU/o1mEPwAAgD+BUyg/v+WHPwAAgD83XSs/1Y6LPwAAgD/3cS4/VFaPPwAAgD8FkjE/tD2TPwAAgD+LvTQ/lkaXPwAAgD/a9Dc/rHKbPwAAgD81ODs/zcOfPwAAgD/bhz4/7TukPwAAgD8F5EE/v2B7PwAAgD8GuyE/mQiBPwAAgD+3qyQ/VXuEPwAAgD/jpic/3gmIPwAAgD/QrCo/ibWLPwAAgD+lvS0/v3+PPwAAgD+u2TA/BmqTPwAAgD8hATQ/+nWXPwAAgD88NDc/UKWbPwAAgD9Gczo/6vmfPwAAgD97vj0/vnWkPwAAgD8sFkE/0ZJ7PwAAgD+bLSE/QSSBPwAAgD8bFyQ/4JmEPwAAgD/fCic/fSuIPwAAgD8QCSo/fdqLPwAAgD/1ES0/UqiPPwAAgD/AJTA/gpaTPwAAgD+1RDM/r6aXPwAAgD8FbzY/mtqbPwAAgD/3pDk/KDSgPwAAgD/P5jw/WrWkPwAAgD/ENEA/dMp7PwAAgD9+kCA/MEKBPwAAgD9vdiM/CLqEPwAAgD+FZiY/Ck6IPwAAgD/+YCk/j/+LPwAAgD8UZiw/E9CPPwAAgD/vdS8/F8GTPwAAgD/kkDI/UdSXPwAAgD8XtzU/cQucPwAAgD/T6Dg/amigPwAAgD9MJjw/PO2kPwAAgD/Sbz8/3vx7PwAAgD/rASA/wl2BPwAAgD9c4iI/INiEPwAAgD/SzCU/3G6IPwAAgD9zwSg/USOMPwAAgD+EwCs/+faPPwAAgD8ryi4/ZuuTPwAAgD+t3jE/OgKYPwAAgD9N/jQ/Sz2cPwAAgD8zKTg/gZ6gPwAAgD+uXzs/2ielPwAAgD/zoT4/kTF8PwAAgD8JbR8/LnqBPwAAgD/bSSI/xvaEPwAAgD+bMCU/3I+IPwAAgD93ISg/0EaMPwAAgD+gHCs/HR2QPwAAgD9SIi4/XhSUPwAAgD+8MjE/My6YPwAAgD8nTjQ/fWycPwAAgD++dDc/E9GgPwAAgD/Lpjo/Gl6lPwAAgD995D0/hWN8PwAAgD/k3x4/S5WBPwAAgD9juCE/MhSFPwAAgD+umiQ/vq+IPwAAgD/vhic/VGmMPwAAgD9mfSo/dEKQPwAAgD82fi0/tjyUPwAAgD+iiTA/yVmYPwAAgD/nnzM/h5ucPwAAgD81wTY/2AOhPwAAgD/P7Tk/25SlPwAAgD/vJT0/SZR8PwAAgD8VVh4/1K+BPwAAgD9RKiE//jCFPwAAgD88CCQ/+c6IPwAAgD/87yY/KYuMPwAAgD/J4Sk/FGeQPwAAgD/Y3Sw/T2SUPwAAgD9e5C8/mYSYPwAAgD+X9TI/vsmcPwAAgD+1ETY/uzWhPwAAgD/4ODk/qMqlPwAAgD+Tazw/"

    private val wbTable: FloatArray by lazy {
        val bytes = Base64.decode(WB_B64, Base64.DEFAULT)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        FloatArray(bytes.size / 4) { bb.float }
    }

    private fun tableAt(ti: Int, si: Int, ch: Int): Float =
        wbTable[(ti * TINT_N + si) * 3 + ch]

    /**
     * 上游 whiteBalanceGains 的双线性查表版：开尔文 2000–12000、色调 −100…+100。
     * 返回值 [r, g, b]，g 恒为 1（按绿归一的增益）。
     */
    fun wbGains(kelvin: Float, tint: Float): FloatArray {
        val k = if (kelvin.isFinite()) kelvin.coerceIn(KELVIN_MIN, KELVIN_MAX) else KELVIN_NEUTRAL
        val tn = if (tint.isFinite()) tint.coerceIn(TINT_MIN, TINT_MAX) else 0f
        val kf = (k - KELVIN_MIN) / 100f
        val tf = (tn - TINT_MIN) / 20f
        val k0 = kf.toInt().coerceIn(0, T_N - 1)
        val k1 = (k0 + 1).coerceAtMost(T_N - 1)
        val t0 = tf.toInt().coerceIn(0, TINT_N - 1)
        val t1 = (t0 + 1).coerceAtMost(TINT_N - 1)
        val fk = (kf - k0).coerceIn(0f, 1f)
        val ft = (tf - t0).coerceIn(0f, 1f)
        val out = FloatArray(3)
        for (c in 0..2) {
            val a = tableAt(k0, t0, c) * (1f - ft) + tableAt(k0, t1, c) * ft
            val b = tableAt(k1, t0, c) * (1f - ft) + tableAt(k1, t1, c) * ft
            out[c] = a * (1f - fk) + b * fk
        }
        return out
    }

    /**
     * 白平衡总增益：色温/色调 × 光源照度倒账 × 旧冷暖/色调细调，按绿归一。
     * 全中性（6504 / 0 / 原生 / 冷暖 0 / 色调 0）返回 null —— 一个槽都不发。
     */
    fun totalGains(cfg: FotufilmCfg): FloatArray? {
        val k = if (cfg.wbKelvin.isFinite()) cfg.wbKelvin else KELVIN_NEUTRAL
        val tone = if (cfg.wbTint.isFinite()) cfg.wbTint else 0f
        val warmth = if (cfg.warmth.isFinite()) cfg.warmth else 0f
        val localTint = if (cfg.tint.isFinite()) cfg.tint else 0f
        val sk = sceneKelvinOf(cfg.sceneLight, cfg.sceneKelvin)
        val neutral = abs(k - KELVIN_NEUTRAL) < 0.5f && abs(tone) < 1e-3f &&
            sk <= 0f && abs(warmth) < 1e-5f && abs(localTint) < 1e-5f
        if (neutral) return null
        val base = wbGains(k, tone)
        var r = base[0]; var g = base[1]; var b = base[2]
        if (sk > 0f) {
            val inv = wbGains(sk, 0f)
            r /= inv[0].coerceAtLeast(1e-3f)
            g /= inv[1].coerceAtLeast(1e-3f)
            b /= inv[2].coerceAtLeast(1e-3f)
        }
        if (abs(warmth) > 1e-5f) {
            val t = exp2(0.5f * warmth.coerceIn(-1f, 1f))
            r *= t; b /= t
        }
        if (abs(localTint) > 1e-5f) g *= exp2(-0.5f * localTint.coerceIn(-1f, 1f))
        val gn = g.coerceAtLeast(1e-3f)
        fun c(v: Float) = (v / gn).coerceIn(0.05f, 16f)
        return floatArrayOf(c(r), c(g), c(b))
    }

    /** 扫描负片模式没有宿主链路：把同一组白平衡增益在客户端线性光里乘上去。 */
    fun applyGainsClient(src: Bitmap, cfg: FotufilmCfg): Bitmap? {
        val gn = totalGains(cfg) ?: return null
        val w = src.width; val h = src.height
        if (w < 2 || h < 2) return null
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val rows = 64
        val buf = IntArray(w * minOf(rows, h))
        val obuf = IntArray(w * minOf(rows, h))
        var y0 = 0
        while (y0 < h) {
            val n = minOf(rows, h - y0)
            src.getPixels(buf, 0, w, 0, y0, w, n)
            var i = 0
            for (yy in 0 until n) {
                for (x in 0 until w) {
                    val c = buf[i]
                    val r = decodeLut[(c ushr 16) and 0xFF] * gn[0]
                    val g = decodeLut[(c ushr 8) and 0xFF] * gn[1]
                    val b = decodeLut[c and 0xFF] * gn[2]
                    obuf[i] = (0xFF shl 24) or (enc(r) shl 16) or (enc(g) shl 8) or enc(b)
                    i++
                }
            }
            out.setPixels(obuf, 0, w, 0, y0, w, n)
            y0 += n
        }
        return out
    }
}
