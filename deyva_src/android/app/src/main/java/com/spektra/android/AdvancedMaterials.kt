package com.spektra.android

/**
 * 高级材质层（r171.9.46）：从 GitHub 源码移植，全部零第三方依赖、离线可构建。
 *
 * 移植来源与许可：
 *  - 颗粒噪声 / 纸张纹理：自写 hash-noise AGSL（思路参考 shady / mirage 的 grain 配方）
 *  - 玻璃折射 [GLASS_SHADER]：kizaki-R/compose-liquid-glass（MIT）的 LIQUID_GLASS_SHADER，
 *    去掉 Haze 依赖，改成吃调用方给的 content（接进本项目 Liquid.kt 的录制层）。
 *  - 果冻透镜 [PILL_LENS_SHADER]：同上仓库（MIT），吃元件自己的内容，不需要背景捕获。
 *  - 四档降级 [GlassQuality]：XRC111/liquid-glass-compose（Apache-2.0）的 GlassQuality.resolve，
 *    保留 isLowRamDevice 降一级的规则。
 *
 * 三层拆解（见对话）：shader 层照搬不打折；管线层接进 Liquid.kt；降级层在这里补齐。
 * 所有 shader 都是纯字符串 + RuntimeShader，API<33 自动走 fallback，不影响 minSdk 24。
 */

import android.app.ActivityManager
import android.content.Context
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

// ─────────────────────────────────────────────────────────────────────────────
// 1. 四档降级（移植自 XRC111/liquid-glass-compose，Apache-2.0）
// ─────────────────────────────────────────────────────────────────────────────
enum class FpGlassQuality {
    Full,     // API 33+ 且非低内存：AGSL 折射 + 色散
    Medium,   // API 31-32 或低内存：RenderEffect 模糊，无折射
    Minimal,  // API 24-30：静态填充 + 发丝边（我们不引 CPU 离屏，避免 OOM）
    Fallback; // API 21-23：纯色

    val hasRefraction: Boolean get() = this == Full
    val hasBlur: Boolean get() = this == Full || this == Medium

    companion object {
        fun resolve(context: Context? = null): FpGlassQuality {
            val sdk = Build.VERSION.SDK_INT
            val lowRam = context?.getSystemService(Context.ACTIVITY_SERVICE)
                ?.let { it as? ActivityManager }?.isLowRamDevice == true
            // 低内存设备强制降一级，避免离屏缓冲 OOM（XRC111 的原始规则）
            if (lowRam) {
                return when {
                    sdk >= Build.VERSION_CODES.TIRAMISU -> Medium
                    sdk >= Build.VERSION_CODES.S -> Minimal
                    else -> Fallback
                }
            }
            return when {
                sdk >= Build.VERSION_CODES.TIRAMISU -> Full
                sdk >= Build.VERSION_CODES.S -> Medium
                sdk >= Build.VERSION_CODES.LOLLIPOP -> Minimal
                else -> Fallback
            }
        }
    }
}

/** 材质档位：跟随系统能力，用户可在设置里强制降级（省电/性能）。 */
object FpMaterials {
    /** null = 自动；非 null = 用户强制档位。改后置为 null 恢复自动。 */
    @Volatile var override: FpGlassQuality? = null

    fun quality(context: Context? = null): FpGlassQuality =
        override ?: FpGlassQuality.resolve(context)
}

// ─────────────────────────────────────────────────────────────────────────────
// 2. 胶片颗粒 / 纸张纹理 shader（自写 hash-noise，零依赖）
// ─────────────────────────────────────────────────────────────────────────────
/**
 * 静态颗粒：fragment 位置哈希 → 单色噪点。不开时间 uniform，所以静止时零帧成本。
 * uAmount 控制强度，uScale 控制颗粒粗细（大=细，小=粗），uTint 是颗粒颜色。
 */
const val FP_GRAIN_SHADER = """
    uniform float2 uSize;
    uniform float uAmount;
    uniform float uScale;
    uniform vec3 uGrainColor;
    float hash(vec2 p) {
        return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453123);
    }
    half4 main(float2 fragCoord) {
        vec2 cell = floor(fragCoord / uScale);
        float n = hash(cell) - 0.5;
        // 双频叠加：细颗粒 + 极淡的团块起伏，像真实片基而不是电视雪花
        float n2 = hash(cell * 0.25 + 17.0) - 0.5;
        float g = (n * 0.75 + n2 * 0.25) * uAmount;
        return half4(uGrainColor * (g + 0.5), abs(g) * 2.0);
    }
"""

/**
 * 蚀刻铭牌受光边：上缘一道暖白高光、下缘一道暗影，模拟金属铭牌/胶片盒的
 * 冲压厚度。纯 Canvas 绘制，零依赖、任何 API 都可用。选中态用暖白，未选用极淡。
 */
fun Modifier.fpEtchedEdge(
    selected: Boolean,
    radiusPx: Float,
): Modifier = this.drawWithContent {
    drawContent()
    val w = size.width
    val h = size.height
    val edge = if (selected) 1.4f else 0.7f
    // 上缘受光：暖白，从左到右淡出
    drawLine(
        color = Color.White.copy(alpha = if (selected) 0.34f else 0.12f),
        start = Offset(radiusPx, edge),
        end = Offset(w - radiusPx, edge),
        strokeWidth = edge,
    )
    // 下缘暗影：压出厚度
    drawLine(
        color = Color.Black.copy(alpha = if (selected) 0.30f else 0.14f),
        start = Offset(radiusPx, h - edge),
        end = Offset(w - radiusPx, h - edge),
        strokeWidth = edge,
    )
}

/**
 * 胶片颗粒底：画在内容**之下**（drawContent 之前），文字/滑杆永远清晰。
 * API<33 是 no-op。amount 很淡（0.03~0.06），只给底色一层片基颗粒。
 */
fun Modifier.fpGrainUnder(
    amount: Float = 0.045f,
    scale: Float = 3f,
    dark: Boolean = false,
): Modifier = this.drawWithContent {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && amount > 0f) {
        val shader = RuntimeShader(FP_GRAIN_SHADER).apply {
            setFloatUniform("uSize", size.width, size.height)
            setFloatUniform("uAmount", amount)
            setFloatUniform("uScale", scale)
            val c = if (dark) floatArrayOf(0.15f, 0.13f, 0.11f) else floatArrayOf(0.94f, 0.925f, 0.886f)
            setFloatUniform("uGrainColor", c[0], c[1], c[2])
        }
        drawRect(brush = androidx.compose.ui.graphics.ShaderBrush(shader))
    }
    drawContent()
}

/**
 * 一层可选的胶片颗粒覆盖。作为 Modifier 链上的最后一层，画在内容之上。
 * API<33 或无颗粒时是 no-op（直接 drawContent），所以 minSdk 不受影响。
 */
fun Modifier.fpGrain(
    amount: Float = 0.08f,
    scale: Float = 3f,
    tint: Color = Color.White,
    enabled: Boolean = true,
): Modifier = this.drawWithContent {
    drawContent()
    if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || amount <= 0f) return@drawWithContent
    val shader = RuntimeShader(FP_GRAIN_SHADER).apply {
        setFloatUniform("uSize", size.width, size.height)
        setFloatUniform("uAmount", amount)
        setFloatUniform("uScale", scale)
        setFloatUniform("uGrainColor", tint.red, tint.green, tint.blue)
    }
    drawRect(
        brush = androidx.compose.ui.graphics.ShaderBrush(shader),
        alpha = 1f,
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// 3. 玻璃折射 shader（移植自 kizaki-R，MIT；去掉 Haze 依赖）
// ─────────────────────────────────────────────────────────────────────────────
/**
 * 吃调用方喂进来的 content（本项目 Liquid.kt 录制的背景层），做：
 *  - 圆角矩形 SDF 裁切 + 1.2px 抗锯齿
 *  - 边缘带内采样坐标向中心位移（平方衰减）→ 厚玻璃透镜放大感
 *  - RGB 三通道位移微差 → 边缘色散
 *  - Fresnel 顶偏亮边 + 1~2px 高光细线
 */
const val FP_GLASS_SHADER = """
    uniform shader content;
    uniform float2 uSize;
    uniform float uRadius;
    uniform float uBand;
    uniform float uDisp;
    uniform float uFresnel;

    float sdRoundRect(float2 p, float2 b, float r) {
        float2 q = abs(p) - b + r;
        return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
    }

    half4 main(float2 fragCoord) {
        float2 halfSize = uSize * 0.5;
        float2 p = fragCoord - halfSize;
        float d = sdRoundRect(p, halfSize, uRadius);
        if (d > 0.0) return half4(0.0);
        float edgeAA = 1.0 - smoothstep(-1.2, 0.0, d);
        float t = clamp(-d / uBand, 0.0, 1.0);
        float bend = (1.0 - t) * (1.0 - t);
        float2 q = abs(p) - halfSize + uRadius;
        float2 n;
        if (q.x > 0.0 && q.y > 0.0) n = normalize(sign(p) * q);
        else if (q.x > q.y) n = float2(sign(p.x), 0.0);
        else n = float2(0.0, sign(p.y));
        float2 disp = -n * bend * uDisp;
        half3 col;
        col.r = content.eval(fragCoord + disp * 1.10).r;
        col.g = content.eval(fragCoord + disp).g;
        col.b = content.eval(fragCoord + disp * 0.90).b;
        float topBias = 0.55 + 0.45 * clamp(-p.y / halfSize.y, -1.0, 1.0);
        float rim = bend * uFresnel * topBias;
        float lineBand = smoothstep(2.5, 0.8, -d);
        col += half3(rim + lineBand * uFresnel * 0.6 * topBias);
        return half4(col * edgeAA, edgeAA);
    }
"""

/**
 * 把 FP_GLASS_SHADER 作为 RenderEffect 挂到当前层。
 * 调用方必须保证底下有录制源（Liquid.kt 的 liquidSource），否则折射采到空层。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
fun fpGlassEffect(
    radiusPx: Float,
    bandPx: Float,
    dispPx: Float,
    fresnel: Float,
): androidx.compose.ui.graphics.RenderEffect {
    val shader = RuntimeShader(FP_GLASS_SHADER).apply {
        setFloatUniform("uRadius", radiusPx)
        setFloatUniform("uBand", bandPx)
        setFloatUniform("uDisp", dispPx)
        setFloatUniform("uFresnel", fresnel)
    }
    return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
}

// ─────────────────────────────────────────────────────────────────────────────
// 4. 果冻透镜 shader（移植自 kizaki-R，MIT）—— 吃元件自己的内容，零依赖
// ─────────────────────────────────────────────────────────────────────────────
/**
 * 选中页签范围内的文字做厚玻璃透镜：各向异性放大（横 uZoom、纵 0.45×）、
 * rim 带 RGB 色散。药丸外原样通过。静止时 uZoom 很小，移动时全开。
 */
const val FP_PILL_LENS_SHADER = """
    uniform shader content;
    uniform float2 uCenter;
    uniform float2 uHalf;
    uniform float uZoom;
    uniform float uChroma;

    float sdRoundRect(float2 p, float2 b, float r) {
        float2 q = abs(p) - b + r;
        return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
    }

    half4 main(float2 fragCoord) {
        float2 p = fragCoord - uCenter;
        float d = sdRoundRect(p, uHalf, uHalf.y);
        if (d >= 0.0) return content.eval(fragCoord);
        float band = max(uHalf.y * 0.8, 1.0);
        float t = clamp(-d / band, 0.0, 1.0);
        float m = smoothstep(0.0, 1.0, t);
        float zx = 1.0 + uZoom * m;
        float zy = 1.0 + uZoom * 0.45 * m;
        float rimMask = t * (1.0 - t) * 4.0;
        float ca = uChroma * rimMask * 0.09;
        float2 baseUv = uCenter + float2(p.x / zx, p.y / zy);
        half4 c;
        c.r = content.eval(uCenter + float2(p.x / (zx * (1.0 + ca)), p.y / zy)).r;
        half4 g = content.eval(baseUv);
        c.g = g.g;
        c.b = content.eval(uCenter + float2(p.x / (zx * (1.0 - ca)), p.y / zy)).b;
        c.a = g.a;
        return c;
    }
"""

/**
 * 果冻透镜 Modifier：给一排页签的文字挂 PILL_LENS_SHADER，选中格做各向异性放大 + 边缘色散。
 *
 * 技术安全性：这支 shader 吃的是**元件自己的内容**（graphicsLayer 的 content 输入），
 * 不引用 liquidSource，所以不会触发"source 子树引用自己玻璃"的 stack overflow。
 * uCenter / uHalf / uZoom 在 graphicsLayer 的绘制阶段每帧更新，动画帧不重组。
 *
 * @param selectedIndex 当前选中格
 * @param count 格数
 * @param zoom 透镜强度，拖动时调大（0.28）、静止时调小（0.04）
 */
fun Modifier.fpPillLens(
    selectedIndex: Int,
    count: Int,
    zoom: Float,
    chroma: Float = 0.5f,
    enabled: Boolean = true,
): Modifier = this.graphicsLayer {
    if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || count <= 0) {
        renderEffect = null
        return@graphicsLayer
    }
    val idx = selectedIndex.coerceIn(0, count - 1)
    val cellW = size.width / count
    val shader = RuntimeShader(FP_PILL_LENS_SHADER).apply {
        setFloatUniform("uCenter", cellW * (idx + 0.5f), size.height / 2f)
        setFloatUniform("uHalf", cellW * 0.46f, size.height * 0.42f)
        setFloatUniform("uZoom", zoom)
        setFloatUniform("uChroma", chroma)
    }
    renderEffect = android.graphics.RenderEffect
        .createRuntimeShaderEffect(shader, "content")
        .asComposeRenderEffect()
}

/**
 * 果冻弹簧参数（移植自 kizaki-R 的 LiquidSegmented）：
 * 前缘快（damping 0.68 / stiffness 900）、后缘慢（0.85 / 380），拖到一半拉伸、松手回弹。
 * 这是纯 Kotlin 数值，跟 Compose 版本无关。
 */
object FpJelly {
    val lead = spring<Float>(dampingRatio = 0.68f, stiffness = 900f)
    val trail = spring<Float>(dampingRatio = 0.85f, stiffness = 380f)
    val settle = spring<Float>(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
}
