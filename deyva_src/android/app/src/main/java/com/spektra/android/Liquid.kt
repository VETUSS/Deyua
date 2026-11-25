package com.spektra.android

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 液态玻璃内核（r116）
 * ==================================================================
 *
 * 上一版（r115）是照着 Kyant 的 Backdrop 写的，但只抄了形状、没抄采样。
 * 三处硬伤合起来，让玻璃退化成"一块会动的磨砂塑料"：
 *
 *  1. **采样源里没有内容**。玻璃只读它背后的那一层，而那一层当时只有一张
 *     径向渐变（[PhotoBackdrop] 的 bmp 参数压根没被用）。所以不管折射做得多
 *     准，透出来的永远是同一片色 —— 用户看到的"玻璃感不行"，一半是这里。
 *
 *  2. **没有 padding**。Kyant 的关键一步是**把图层向外扩一圈再取样**：
 *     `layer.record(size + 2*padding)`、录制时 `translate(padding)`、
 *     `layer.topLeft = -padding`。模糊和折射在边缘之外仍取得到内容，边缘才是
 *     实的。本版直接在原位裁，边缘一圈采不到东西 —— 表现为玻璃四周发黑、
 *     圆角处像被啃掉一块。
 *
 *  3. **shader 少三样东西**：`offset`（抵消 padding 造成的坐标偏移）、
 *     `normalize(grad)`（不归一化时圆角处的位移方向短掉一半，折射在最该
 *     明显的地方反而最弱）、`depthEffect`（让玻璃中心也有轻微透镜感）。
 *     色散也不是他那套七点采样。
 *
 * 这一版按原样移植。**玻璃里现在真的是后面的内容，边缘会把它吸进去、
 * 四角会散出彩边。**
 *
 * ## 降级
 *
 *  · API ≥ 33：模糊 + 折射 + 色散（AGSL RuntimeShader）
 *  · API 31/32：只有模糊（`RuntimeShader` 在 33 才公开）
 *  · API < 31：退回填充 + 描边（连 RenderEffect 都没有）
 */
object Liquid {
    /**
     * 面板 / 表（r122：透明加重）。
     *
     * r121 为了"重"把模糊推到 12dp、tint 压到 46%，真机上那个组合读起来是
     * **一块奶白色的板**：确实厚了，但背后那张照片几乎消失了 —— 用户的原话
     * 是「效果不够透明」。这两件事在同一条链上是**反向的**：厚 = 模糊大、
     * 折射宽；透 = tint 低。r121 同时把两个都往上推，等于把玻璃做成了磨砂塑料。
     *
     * 这一版把矛盾拆开：模糊继续加（14dp，糊得越狠越像"隔着介质看"），
     * tint 反而砍掉近一半（0.40 → 0.24）。糊 + 透 = 厚厚的清玻璃；
     * 糊 + 白 = 磨砂亚克力。这是两种完全不同的材料。
     */
    val blurPanel = 12.dp
    /** 顶栏 / 小胶囊。面积小，糊太狠会把字也带走，取面板的 2/3。 */
    val blurBar = 9.dp
    /** 浮在照片上的状态胶囊。 */
    val blurChip = 6.dp

    /**
     * 折射带宽度（dp）。边缘往里这么深的一段参与折射，再往里是平面。
     *
     * 28dp：比 r121 的 30 略收。带宽决定"边缘那圈弯得多厚"，收 2dp 是为了
     * 让四角不再出现一块明显的"卷边"——那正是用户说的「边边角角太突兀」。
     */
    val refractionHeight = 28.dp

    /**
     * 折射位移（dp）。**这一版最关键的一个数。**
     *
     * 位移越大，边缘的内容被拉得越歪。r121 是 112dp（带宽 3.7 倍），在真机上
     * 表现为四角一块放射状色斑 —— 够"液态"，但很"吵"。现在 96dp，
     * 配合更低的 tint，边缘的形变看得见、又不抢内容。
     */
    val refractionAmount = 96.dp

    /**
     * 中心透镜强度 0~1。它给整块面一个向外的径向分量 —— 玻璃读起来是一块
     * 凸透镜，而不是"中间平的、只有边上卷起来"。
     */
    const val depthEffect = 0.9f

    /**
     * 色散（r122：2.0 → 0.55）。
     *
     * **这是"没照片时下方那一片彩色"的直接来源。** 色散按象限加权，在四角
     * 权重最大；玻璃背后是均匀的米白纸时，色散把同一种白拆成红蓝两条 ——
     * 于是空状态下面板的四个角各挂一块彩虹斑。有照片时它是彩边，没照片时
     * 它是脏点。
     *
     * 0.55：仍然能在四角看出一点点彩，但不足以在纯色底上变成色斑。
     *
     * [r123] 再降到 0.20。米白纸是**大面积纯色**，色散在这种底上最藏不住：
     * 顶栏、面板的上缘会挂出一条青↔黄的彩线（真机上截图看得一清二楚，
     * 放大后像一条霓虹灯管）。有照片时它是"彩边"，压在纸上时它是"脏边"——
     * 液态的两个主要证据是边缘内吸和四角形变，色散只是第三位，让位给它。
     */
    const val dispersion = 0.20f

    /**
     * 透出内容的鲜艳度。白玻璃会把背后的颜色"洗掉"一档，这一道补回来。
     * 1.7 是上限附近：再高红衣服会溢色。
     */
    const val saturation = 1.7f

    /**
     * 面板是否正在被拖动（r123）。
     *
     * 拖拽时面板的高度每帧都在变，而折射 shader 的 uniform 里带 `size` ——
     * 尺寸一变，整条 RenderEffect 就得重建（GPU 上要重新分配两张临时纹理），
     * 拖动就变成幻灯片，玻璃里的内容也跟着"闪"。
     *
     * 所以拖动期间**只留模糊**（模糊效果与尺寸无关，可以一直复用同一份），
     * 松手再挂回折射。代价是拖动那几百毫秒里边缘少一点点形变，换来的是
     * 一条稳定的、不闪的面板。
     */
    @Volatile
    var dragging: Boolean = false
}

/** 背景源。一块屏幕只该有一个 —— 它把"玻璃后面是什么"集中到一处。 */
@Stable
class LiquidSource internal constructor(internal val layer: GraphicsLayer) {
    internal var coords: LayoutCoordinates? = null

    /**
     * 是否真的录制（r122）。
     *
     * 一块整屏的源（主界面）只在有浮层压上来时才需要被采样。关掉之后
     * [LiquidSourceNode] 直接 `drawContent()`，不建 RenderNode、不占纹理 ——
     * 也就是"没人看的时候，采样这件事的成本为零"。
     *
     * 读的是普通 var：节点每帧都会读一次，所以下一次重绘就生效，不需要
     * 触发重组（浮层出现本身就会重绘）。
     */
    internal var active: Boolean = true

    internal val ready: Boolean get() = coords?.isAttached == true
}

/**
 * 建一个背景源。挂在要"被折射"的那层内容上（照片底衬），只建一次。
 *
 * @param active 初始是否录制。整屏级的源传 false，等浮层出现时再置 true。
 */
@Composable
fun rememberLiquidSource(active: Boolean = true): LiquidSource {
    val layer = rememberGraphicsLayer()
    return remember(layer, active) { LiquidSource(layer).also { it.active = active } }
}

/**
 * 把这一层内容录进 [LiquidSource]。**必须画在所有玻璃之前** —— 绘制顺序
 * 就是采样顺序，玻璃只能读到它之前已经画完的东西。
 */
fun Modifier.liquidSource(source: LiquidSource): Modifier =
    this then LiquidSourceElement(source)

private class LiquidSourceElement(val source: LiquidSource) :
    ModifierNodeElement<LiquidSourceNode>() {
    override fun create() = LiquidSourceNode(source)
    override fun update(node: LiquidSourceNode) { node.source = source }
    override fun InspectorInfo.inspectableProperties() { name = "liquidSource" }
    override fun equals(other: Any?) = other is LiquidSourceElement && other.source === source
    override fun hashCode() = source.hashCode()
}

private class LiquidSourceNode(var source: LiquidSource) :
    DrawModifierNode, GlobalPositionAwareModifierNode, Modifier.Node() {

    override fun ContentDrawScope.draw() {
        val layer = source.layer
        val w = size.width
        val h = size.height
        if (!source.active || w < 2f || h < 2f) { drawContent(); return }
        val sizeI = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1))
        // 录一次、显示一次：内容只画一遍，屏幕上的像素来自 RenderNode。
        layer.record(sizeI) { this@draw.drawContent() }
        drawLayer(layer)
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (coordinates.isAttached) source.coords = coordinates
    }

    override fun onDetach() { source.coords = null }
}

// ================================================================ 玻璃

/**
 * 液态玻璃面（r122：更透、更柔、会受光）。
 *
 * @param source 背景源。为 null 时退化成填充玻璃（调用方不必写分支）。
 * @param tint 压在模糊背景上的色。**亮底上是白**，不是黑。r122 从 0.46 砍到
 *   0.24：厚度交给模糊，白度只用来保证文字对比度，不用来"做一块板"。
 * @param rimTop 上缘白边的强度（0~1）。0.70 而不是 0.92 —— 0.92 是一条硬白线，
 *   在白纸上会读成"描边"，0.70 才读成"受光的边"。
 * @param rimBottom **下缘深边的强度**（r122 起更弱）。亮底上"厚度"靠这一道，
 *   但它是**影子**不是描边，0.06 给一点点就够。
 * @param shine 是否跟随手指位置出一块柔光。整个界面里只有"有实体感"的玻璃
 *   （面板 / 表 / 顶栏）开；小胶囊关掉，否则一屏几十个高光会很吵。
 */
fun Modifier.liquidGlass(
    source: LiquidSource?,
    radius: Dp = Dv.rCard,
    blur: Dp = Liquid.blurPanel,
    refractionHeight: Dp = Liquid.refractionHeight,
    refractionAmount: Dp = Liquid.refractionAmount,
    depthEffect: Float = Liquid.depthEffect,
    dispersion: Float = Liquid.dispersion,
    tint: Color = Color.White.copy(alpha = 0.24f),
    rimTop: Float = 0.70f,
    rimBottom: Float = 0.06f,
    specular: Float = 0.20f,
    shine: Boolean = true,
    /** 板体厚度渐变强度（r128）。0 = 关。不是描边，是整块板的上亮下暗。 */
    bevel: Float = 0.42f,
    /**
     * 端头反光强度（r128）。0 = 关。
     *
     * 一条**横向**渐变描边：左右两端点亮、中间 64% 全透明。它只出现在胶囊
     * 的两个圆角端头上，所以读作"端头受光"，不会像纵向描边那样变成一条横线。
     */
    capRim: Float = 0f,
    /**
     * 折射采样外扩（r127.1）。
     *
     * 折射把**形状外侧**的内容拉进边缘，所以采样点一定会越过图层边界。
     * 外扩不够时 `content.eval` 被钳住，钳住/没钳住的分界就是一条硬线 ——
     * 这才是屏级栏白线的真因。开启后按 `max(blur, refractionAmount)` 外扩，
     * 采样永远落在真实内容上，既不钳位也不截断。
     *
     * 只给小尺寸的栏开：面板很大，96dp 位移带来的外扩会白吃一倍显存。
     */
    refractionPad: Boolean = false,
    /**
     * 顶面柔光（r127.1）。0 = 关。
     *
     * 玻璃"顶面受光"不能靠 1dp 白描边（那是一道线），要靠一块**渐变亮面**：
     * 上缘 0.2 左右、到 55% 高度归零。边缘仍然有厚度，但没有硬边可读。
     */
    topSheen: Float = 0f,
    /**
     * 两端的角部反光（r127.2）。0 = 关。
     *
     * 平底（米白纸面）上，折射没有东西可弯，玻璃就只剩一块"磨砂板"。
     * 真实玻璃的圆角是光线最集中的地方：胶囊左右两个上角各有一小块高光。
     * 用两个径向渐变画在**圆角内侧**（而不是沿整条边描一道），既能把
     * "这是一块有厚度的玻璃"读出来，也不会形成任何横贯的线。
     */
    cornerGlow: Float = 0f,
    /**
     * 采样位置覆盖（r130）。
     *
     * 正常玻璃的采样偏移来自两个节点的布局坐标差。但**可拖动的指示器**用
     * `graphicsLayer.translationX` 移动 —— 那是绘制期变换，布局坐标始终在
     * 第一格，于是 `localPositionOf` 算出的偏移永远为 0：玻璃里折射到的
     * 永远是第一格背后的内容，滑到第三格字也不跟着变。
     *
     * 传这个 lambda 时用它给的偏移（指示器视觉左上角在 source 坐标系里的
     * 位置），布局坐标不再参与。参数为 null 时行为不变。
     */
    sampleAt: (() -> Offset)? = null,
    /**
     * [r130] 凸透镜模式。true 时 `refractionHeight` 直接当作整块面的采样收缩量
     * （px），字被轻轻放大弯折而不被撕碎 —— 专门给分段滑块上的文字用。
     */
    lens: Boolean = false,
): Modifier = composed {
    val layer = rememberGraphicsLayer()
    // 手指落在哪，柔光就在哪。这不是装饰：一块真的玻璃，你按住它的时候
    // 反光会跟着挪 —— 固定的那道渐光是"贴图"，会动的那道才是"材质"。
    var held by remember { mutableStateOf(false) }
    var sx by remember { mutableFloatStateOf(0.5f) }
    var sy by remember { mutableFloatStateOf(0.22f) }
    val shineA by animateFloatAsState(
        if (held) 1f else 0f, tween(if (held) 110 else 320), label = "glassShine",
    )
    this then LiquidGlassElement(
        source = source,
        layer = layer,
        radius = radius,
        blur = blur,
        refractionHeight = refractionHeight,
        refractionAmount = refractionAmount,
        depthEffect = depthEffect,
        dispersion = dispersion,
        tint = tint,
        rimTop = rimTop,
        rimBottom = rimBottom,
        specular = specular,
        bevel = bevel,
        capRim = capRim,
        refractionPad = refractionPad,
        topSheen = topSheen,
        cornerGlow = cornerGlow,
        shineX = sx,
        shineY = sy,
        shineA = shineA,
        sampleAt = sampleAt,
        lens = lens,
    ) then (if (shine) Modifier.pointerInput(Unit) {
        // Initial 档：只看、不消费。消费掉的话面板里的滚动和点击全部失效。
        //
        // [r122] 位置只在**按下那一刻**记一次，移动时不更新。
        // 一开始是跟着手指走的，但那样每帧都要写状态 → 整块玻璃重组 →
        // 拖滑杆时掉帧。而且物理上也不对：光源是固定的，玻璃动了才有光斑移动，
        // 手指在玻璃上滑并不改变入射角。按一次亮一下、跟着这个位置亮，够了。
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val c = e.changes.firstOrNull() ?: continue
                if (c.pressed) {
                    if (!held) {
                        sx = (c.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        sy = (c.position.y / size.height.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        held = true
                    }
                } else if (e.changes.none { it.pressed }) {
                    held = false
                }
            }
        }
    } else Modifier)
}

private class LiquidGlassElement(
    val source: LiquidSource?,
    val layer: GraphicsLayer,
    val radius: Dp,
    val blur: Dp,
    val refractionHeight: Dp,
    val refractionAmount: Dp,
    val depthEffect: Float,
    val dispersion: Float,
    val tint: Color,
    val rimTop: Float,
    val rimBottom: Float,
    val specular: Float,
    val bevel: Float,
    val capRim: Float = 0f,
    val refractionPad: Boolean = false,
    val topSheen: Float = 0f,
    val cornerGlow: Float = 0f,
    val shineX: Float = 0.5f,
    val shineY: Float = 0.2f,
    val shineA: Float = 0f,
    val sampleAt: (() -> Offset)? = null,
    val lens: Boolean = false,
) : ModifierNodeElement<LiquidGlassNode>() {
    override fun create() = LiquidGlassNode(
        source, layer, radius, blur, refractionHeight, refractionAmount,
        depthEffect, dispersion, tint, rimTop, rimBottom, specular, bevel, capRim,
        refractionPad, topSheen, cornerGlow, shineX, shineY, shineA, sampleAt, lens)
    override fun update(node: LiquidGlassNode) {
        node.source = source; node.layer = layer; node.radius = radius; node.blur = blur
        node.refractionHeight = refractionHeight; node.refractionAmount = refractionAmount
        node.depthEffect = depthEffect; node.dispersion = dispersion
        node.tint = tint; node.rimTop = rimTop; node.rimBottom = rimBottom; node.specular = specular
        node.bevel = bevel; node.capRim = capRim
        node.refractionPad = refractionPad; node.topSheen = topSheen
        node.cornerGlow = cornerGlow
        node.shineX = shineX; node.shineY = shineY; node.shineA = shineA
        node.sampleAt = sampleAt
        node.lens = lens
    }
    override fun InspectorInfo.inspectableProperties() { name = "liquidGlass" }
    override fun equals(other: Any?): Boolean {
        if (other !is LiquidGlassElement) return false
        return other.source === source && other.layer === layer && other.radius == radius &&
            other.blur == blur && other.refractionHeight == refractionHeight &&
            other.refractionAmount == refractionAmount && other.depthEffect == depthEffect &&
            other.dispersion == dispersion && other.tint == tint && other.rimTop == rimTop &&
            other.rimBottom == rimBottom && other.specular == specular &&
            other.bevel == bevel && other.capRim == capRim &&
            other.refractionPad == refractionPad &&
            other.topSheen == topSheen && other.cornerGlow == cornerGlow &&
            other.shineX == shineX && other.shineY == shineY && other.shineA == shineA &&
            other.sampleAt === sampleAt && other.lens == lens
    }
    override fun hashCode() = layer.hashCode()
}

private class LiquidGlassNode(
    var source: LiquidSource?,
    var layer: GraphicsLayer,
    var radius: Dp,
    var blur: Dp,
    var refractionHeight: Dp,
    var refractionAmount: Dp,
    var depthEffect: Float,
    var dispersion: Float,
    var tint: Color,
    var rimTop: Float,
    var rimBottom: Float,
    var specular: Float,
    var bevel: Float = 0.42f,
    var capRim: Float = 0f,
    var refractionPad: Boolean = false,
    var topSheen: Float = 0f,
    var cornerGlow: Float = 0f,
    var shineX: Float = 0.5f,
    var shineY: Float = 0.2f,
    var shineA: Float = 0f,
    var sampleAt: (() -> Offset)? = null,
    var lens: Boolean = false,
) : DrawModifierNode, GlobalPositionAwareModifierNode, Modifier.Node() {

    private var coords: LayoutCoordinates? = null
    private var effectKey: String? = null
    private var effect: RenderEffect? = null
    private val path = Path()

    override fun ContentDrawScope.draw() {
        val w = size.width
        val h = size.height
        val r = radius.toPx().coerceAtMost(min(w, h) / 2f)

        var sampled = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val src = source
            val srcLayer = src?.layer
            val srcCoords = src?.coords
            val mine = coords
            if (srcLayer != null && srcCoords != null && mine != null &&
                srcCoords.isAttached && mine.isAttached && w > 2f && h > 2f
            ) {
                    // [r130] 可拖动的指示器用 sampleAt 直接给视觉位置（绘制期
                    // translationX 不改变布局坐标，localPositionOf 会永远算成 0）。
                    // 普通玻璃仍走布局坐标差。
                    val off = sampleAt?.invoke()
                        ?: runCatching { srcCoords.localPositionOf(mine) }.getOrNull()
                    if (off != null) {
                    // ① padding：往外各扩一圈再取样。
                    //
                    // 这是 r115 漏掉、也最要命的一步。模糊要把边缘之外的颜色
                    // 混进来，折射要把更外面的内容拉进边缘 —— 两者都需要
                    // "边界外还有内容"。不扩的话边缘采样落在图层外面 = 透明，
                    // 玻璃四周一圈发黑、圆角处像被啃掉。
                    //
                    // padding 按 Kyant 的算法：模糊半径减去折射带。
                    //
                    // 折射只在形状**内部**采样（位移方向朝内），所以折射本身
                    // 不需要外扩；需要外扩的只有模糊。而折射带（24dp）通常
                    // 比模糊半径（8dp）大得多，两者相减结果就是 0 ——
                    // 也就是大多数情况下**根本不用扩**，这一层开销量是零。
                    // [r127.1] 外扩必须覆盖**折射位移**，不能只覆盖模糊。
                    //
                    // 折射是把形状外侧的内容拉进边缘：边缘处位移等于
                    // refractionAmount，采样点整段落在图层外面。以前只扩
                    // `blur - refractionHeight`，对小尺寸栏恒为 0，于是整条
                    // 上缘的采样被钳在同一行 —— 钳住/没钳住的分界就是用户看到的
                    // 那条"白线"。开关打开时按 max(blur, amount) 扩，采样踩在
                    // 真实内容上，边缘能弯、也没有分界。
                    val padPx = if (refractionPad) {
                        max(blur.toPx(), refractionAmount.toPx())
                    } else {
                        max(0f, blur.toPx() - refractionHeight.toPx())
                    }
                    val pad = padPx.roundToInt().coerceAtLeast(0)

                    // ② 从背景层里挖出"我背后那一块"（含外扩的一圈）
                    layer.record(IntSize(w.toInt() + pad * 2, h.toInt() + pad * 2)) {
                        // 先铺一层黑：外扩的那一圈常常落到背景层外面，
                        // 采样到透明会让玻璃边缘"透出"界面下面的东西。
                        drawRect(Dv.stage, size = Size(size.width, size.height))
                        translate(pad - off.x, pad - off.y) { drawLayer(srcLayer) }
                    }
                    layer.topLeft = IntOffset(-pad, -pad)

                    val eff = obtainEffect(w, h, r, pad.toFloat(), density)
                    if (eff != null) layer.renderEffect = eff
                    // [r118] 首次采样成功时记一行。
                    //
                    // 玻璃这一路全是运行时才成立的东西（RenderEffect、AGSL、
                    // 图层坐标），出了问题是"看得见但看不出来为什么"。没有这一行，
                    // 我只能靠猜参数；有了它，日志里能直接读到：这块玻璃多大、
                    // 圆角多少、位移给了多少、有没有走到折射分支。
                    GlassProbe.once(
                        "${w.toInt()}x${h.toInt()}@${r.toInt()}",
                        "glass ${w.toInt()}x${h.toInt()} r=${r.toInt()}px pad=$pad " +
                            "blur=${blur.value}dp refr=${refractionHeight.value}/${refractionAmount.value}dp " +
                            "eff=${if (eff != null) "on" else "null"}"
                    )

                    // ③ 按形状裁一次再贴回来 —— clip 在 layer 外面做，
                    //    因为 renderEffect 作用的是整张图层，裁在里面折射会被切掉。
                    path.reset()
                    path.addOutline(
                        Outline.Rounded(RoundRect(Rect(0f, 0f, w, h), CornerRadius(r)))
                    )
                    clipPath(path) { drawLayer(layer) }
                    sampled = true
                }
            }
        }
        if (!sampled) {
            drawRoundRect(
                Dv.glassRegular,
                cornerRadius = CornerRadius(r),
                size = Size(w, h),
            )
        }

        // ④ 压在模糊背景上的色（亮底：乳白，保证文字对比度）
        drawRoundRect(tint, cornerRadius = CornerRadius(r), size = Size(w, h))

        // ④b 顶面柔光（r127.1）。
        //
        // 玻璃的"顶面受光"是一块**面**，不是一条线。用 1dp 描边去表达它，
        // 在亮底上一定读成描边；改用从上到 55% 高度归零的白色渐变，
        // 顶面亮一档、往下自然消失，边缘厚度仍然读得出来，但没有硬边。
        if (topSheen > 0f) {
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = topSheen),
                    0.55f to Color.White.copy(alpha = topSheen * 0.20f),
                    1f to Color.Transparent,
                    startY = 0f,
                    endY = h * 0.55f,
                ),
                cornerRadius = CornerRadius(r),
                size = Size(w, h),
            )
        }

        // ④c 角部反光（r127.2）。
        //
        // 平底上没有内容可折射时，玻璃的"厚"只能靠圆角处的聚光读出来 ——
        // 真实胶囊的两个上角一定有光。这里用两个径向渐变压在圆角内侧，
        // 位置在 r 附近、半径约 1.9r，衰减到完全透明；不是沿边描线，
        // 所以不会有"横贯白线"的读法。
        if (cornerGlow > 0f) {
            path.reset()
            path.addOutline(
                Outline.Rounded(RoundRect(Rect(0f, 0f, w, h), CornerRadius(r)))
            )
            clipPath(path) {
                val rad = maxOf(r * 1.9f, h * 0.75f)
                val cx = r * 0.78f
                val cy = r * 0.55f
                for (c in listOf(Offset(cx, cy), Offset(w - cx, cy))) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to Color.White.copy(alpha = cornerGlow),
                            0.55f to Color.White.copy(alpha = cornerGlow * 0.18f),
                            1f to Color.Transparent,
                            center = c,
                            radius = rad,
                        ),
                        radius = rad,
                        center = c,
                    )
                }
            }
            // 后面的 specular 还要用 path 做别的，不还原也没关系 ——
            // 这里之后没有再读 path 的旧内容。
        }

        // ⑤ 斜射高光（r122）。
        //
        // r121 这里是从上到下的一条垂直白渐变（峰值 0.42、覆盖 42% 高度）。
        // 真机上它读起来是"给面板刷了一层白漆"，因为**真实的反光不是均匀的**：
        // 光从左上斜射进来，只在受光的那一面亮，另一面没有。
        //
        // 所以换成一条沿对角线的渐变（左上 → 右下），峰值留在左上角，
        // 到对角线另一端已经归零。同一个界面里，这一道比上一道淡一半
        // （specular 0.20），但方向感让它更像光。
        if (specular > 0f) {
            drawRoundRect(
                Brush.linearGradient(
                    0f to Color.White.copy(alpha = specular),
                    0.30f to Color.White.copy(alpha = specular * 0.26f),
                    1f to Color.Transparent,
                    start = Offset(0f, 0f),
                    end = Offset(w * 0.95f, h * 0.70f),
                ),
                cornerRadius = CornerRadius(r),
                size = Size(w, h),
            )
        }

        // ⑤b 手指处的柔光（r122）。
        //
        // 位置由 `liquidGlass` 里的 pointerInput 给，归一化到 0~1。它压在最上面
        // （但在字下面），所以按住时玻璃"亮了一下"，松手 320ms 淡回去。
        // 这一下就是"材质"和"贴图"的分界 —— 炫光会跟着手走。
        if (shineA > 0.01f) {
            val c = Offset(w * shineX, h * shineY)
            val rad = maxOf(w, h) * 0.60f
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.22f * shineA),
                    0.55f to Color.White.copy(alpha = 0.06f * shineA),
                    1f to Color.Transparent,
                    center = c,
                    radius = rad,
                ),
                radius = rad,
                center = c,
            )
        }

        // ⑥ 上缘受光：**一条带，不是一条线**（r128）。
        //
        // r122–r127 这里一直是一条 1dp 的描边 + 一道内侧 1dp 倒角，两者都是
        // `Stroke`。在米白纸面上，两条近白细线相距 1.5px 叠在一起，无论把 alpha
        // 压到多低，都只会读出同一样东西：**一条横贯的白线**。这就是 r126、
        // r127.1 两次「修好了」又复发的原因 —— 我改的是它的亮度，不是它的形状。
        //
        // 真实玻璃的倒角从来不是线：光在边缘 4–10dp 的圆角面上连续衰减，
        // 读出来是"边缘亮了一档"。所以这里改成**填充带**：从 y=0 起 55% 峰值、
        // 到 band 末端归零的白色渐变。band 取 10dp 与 30% 高度的较小值 ——
        // 52dp 的屏级栏上是 10dp 宽的受光面，190dp 的表面上也只有 10dp，
        // 都不会变成一条硬边。
        if (rimTop > 0f) {
            val band = min(h * 0.30f, 10.dp.toPx()).coerceAtLeast(1f)
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = rimTop * 0.55f),
                    0.55f to Color.White.copy(alpha = rimTop * 0.16f),
                    1f to Color.Transparent,
                    startY = 0f,
                    endY = band,
                    tileMode = TileMode.Clamp,
                ),
                cornerRadius = CornerRadius(r),
                size = Size(w, h),
            )
        }

        // ⑥b 端头反光（r128）。
        //
        // 胶囊两端是光线最集中的地方。用一条**横向**渐变的描边：两端亮、
        // 中间 64% 完全透明。它在几何上仍然是一条 1dp 线，但这条线只在左右
        // 两个圆角上出现，读者看到的是"两个端头被照亮了"，而不是一条横线 ——
        // 这正是 iOS 那种玻璃胶囊最容易被认出来的特征。
        if (capRim > 0f) {
            val rimPx = 1.dp.toPx()
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    0f to Color.White.copy(alpha = capRim),
                    0.10f to Color.White.copy(alpha = capRim * 0.42f),
                    0.26f to Color.Transparent,
                    0.74f to Color.Transparent,
                    0.90f to Color.White.copy(alpha = capRim * 0.42f),
                    1f to Color.White.copy(alpha = capRim),
                ),
                cornerRadius = CornerRadius(r),
                size = Size(w, h),
                style = Stroke(width = rimPx),
            )
        }

        // ⑦ 板体厚度（r128 取代内倒角）。
        //
        // 原来那道 1dp 内倒角同样是横线。玻璃"有厚度"读的是**整块板**的
        // 上下渐变：顶面略亮、底面略暗，中间过渡。0.06 / 0.05 的幅度肉眼
        // 几乎说不出哪里变了，但一块 30% 透明的板会立刻从"平的贴纸"变成
        // "有体积的块"。这是渐变的功劳，不是线的功劳。
        if (bevel > 0f && h > 18.dp.toPx()) {
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = bevel * 0.14f),
                    0.45f to Color.Transparent,
                    1f to Color.Black.copy(alpha = bevel * 0.10f),
                ),
                cornerRadius = CornerRadius(r),
                size = Size(w, h),
            )
        }

        // ⑧ 下缘内侧的压暗。
        //
        // 光从上来，玻璃下缘的内侧一定会暗一档 —— 真实的一块厚玻璃就是这样
        // 和"一张半透明贴纸"区分开。渐变从透明开始，所以它没有任何硬边。
        // r122：0.13 → 0.07，否则面板底部会积一条脏灰。
        // [r127.1] 门槛 80 → 40dp：52dp 的屏级栏也要有"下缘内侧暗一档"，
        // 否则去掉描边后它读起来是一张平整的塑料片。渐变从 55% 开始，
        // 底部只压 0.055，不积脏灰。
        if (h > 40.dp.toPx()) {
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0f to Color.Transparent,
                    1f to Color.Black.copy(alpha = if (h > 80.dp.toPx()) 0.07f else 0.055f),
                    startY = h * 0.55f,
                    endY = h,
                ),
                cornerRadius = CornerRadius(r),
                size = Size(w, h),
            )
        }

        drawContent()
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (coordinates.isAttached) coords = coordinates
    }

    override fun onDetach() {
        coords = null
        effectKey = null
        effect = null
    }

    // ------------------------------------------------------------ 效果链

    @RequiresApi(Build.VERSION_CODES.S)
    private fun obtainEffect(
        w: Float, h: Float, r: Float, padPx: Float, density: Float,
    ): RenderEffect? {
        // [r130] lens 模式用的是 refractionHeight 当位移，amount 可能为 0；
        // 另外分段滑块拖动时 Liquid.dragging 是 false（那是面板的 flag），
        // 但保险起见 lens 模式也不受它影响。
        val shaderOn = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (lens || refractionAmount > 0.dp) && r > 0.5f &&
            (lens || !Liquid.dragging)
        // 尺寸按 2px 量化进 key：面板拖动时高度每帧都在变，若按精确像素做 key，
        // 每帧都会重建一次 RenderEffect（GPU 上要重新分配两个临时纹理），
        // 拖动就变成幻灯片。
        val wq = (w / 2f).roundToInt()
        val hq = (h / 2f).roundToInt()
        // [r123] 没有折射时这条效果链**和尺寸无关**（只有 colorFilter + 模糊），
        // 所以 key 里也不该带尺寸 —— 否则拖动期间照样每 2px 重建一次。
        val key = if (shaderOn) {
            "$wq/$hq/$r/$density/${blur.value}/$refractionHeight/$refractionAmount/" +
                "$depthEffect/$dispersion/$shaderOn/$lens"
        } else {
            "plain/${r}/${density}/${blur.value}/$shaderOn"
        }
        if (key == effectKey) return effect

        // 效果链三层，顺序不能换，和 demo 的书写顺序一一对应：
        //
        //   vibrancy()  → blur()    → lens()
        //   colorFilter   BlurEffect  RuntimeShader
        //
        // Kyant 的 `chain()` 每次把新效果放到**外层**，所以后写的最后执行。
        // 也就是说：先给内容上饱和度，再模糊，最后沿边缘折射。反过来做的话，
        // 折射采样到的是没调过色的灰内容，玻璃里永远蒙一层灰。
        val blurPx = blur.value * density
        var e: RenderEffect? = AndroidVibrant
            ?.let {
                android.graphics.RenderEffect
                    .createColorFilterEffect(it)
                    .asComposeRenderEffect()
            }
        if (blurPx > 0.5f) {
            val blurFx = BlurEffect(null, blurPx, blurPx, TileMode.Clamp)
            e = if (e != null) android.graphics.RenderEffect
                .createChainEffect(blurFx.asAndroidRenderEffect(), e.asAndroidRenderEffect())
                .asComposeRenderEffect()
            else blurFx
        }
        if (shaderOn) {
            val shader = LiquidShader.refraction(
                w = w, h = h,
                offset = -padPx,
                radii = floatArrayOf(r, r, r, r),
                height = refractionHeight.value * density,
                amount = refractionAmount.value * density,
                depthEffect = depthEffect,
                dispersion = dispersion,
                lensMode = lens,
            )
            val refract = shader?.let {
                android.graphics.RenderEffect
                    .createRuntimeShaderEffect(it, "content")
                    .asComposeRenderEffect()
            }
            e = if (e != null && refract != null) android.graphics.RenderEffect
                .createChainEffect(refract.asAndroidRenderEffect(), e.asAndroidRenderEffect())
                .asComposeRenderEffect()
            else refract ?: e
        }
        effectKey = key
        effect = e
        return e
    }
}

/**
 * 饱和度 1.5 的颜色矩阵 —— 和 demo 的 `vibrancy()` 是同一组系数
 * （0.213 / 0.715 / 0.072，即 Rec.709 的亮度权重）。
 *
 * 为什么非要有这一道：玻璃本身会被 tint 压暗一档，如果透出来的内容还是
 * 原来的饱和度，整体就显得"蒙了一层灰膜"。真实玻璃后面的颜色反而更艳 ——
 * 光在玻璃里来回反射几次，色纯度是上升的。这一道补的就是这个。
 */
private val AndroidVibrant: android.graphics.ColorFilter? by lazy {
    runCatching {
        val sat = Liquid.saturation
        val inv = 1f - sat
        val r = 0.213f * inv
        val g = 0.715f * inv
        val b = 0.072f * inv
        android.graphics.ColorMatrixColorFilter(
            android.graphics.ColorMatrix(
                floatArrayOf(
                    r + sat, g, b, 0f, 0f,
                    r, g + sat, b, 0f, 0f,
                    r, g, b + sat, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
        )
    }.getOrNull()
}

// ================================================================ AGSL

private object LiquidShader {
    @Language("AGSL")
    private const val SDF = """
float radiusAt(float2 c, float4 radii) {
    if (c.x >= 0.0) { return c.y <= 0.0 ? radii.y : radii.z; }
    return c.y <= 0.0 ? radii.x : radii.w;
}
float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 q = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(q, 0.0)) - radius;
    float inside = min(max(q.x, q.y), 0.0);
    return outside + inside;
}
float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 q = abs(coord) - (halfSize - float2(radius));
    if (q.x >= 0.0 || q.y >= 0.0) { return sign(coord) * normalize(max(q, 0.0)); }
    float gx = step(q.y, q.x);
    return sign(coord) * float2(gx, 1.0 - gx);
}"""

    /**
     * 圆角矩形折射 + 七点色散。**逐行对齐 Kyant 的
     * RoundedRectRefractionWithDispersionShaderString** —— 不这么写，液态的
     * 三个特征（边缘内吸、四角彩边、中心微透镜）会缺两个。
     *
     * 三处和 r115 的差别，都是它不够"玻璃"的直接原因：
     *
     *  · `coord + offset`：图层扩了 padding，坐标原点整体偏了 padding，
     *    不补回来 SDF 会算错位置 —— 玻璃的圆角落在图层外面，等于没有圆角。
     *  · `normalize(grad + depthEffect * normalize(c))`：梯度不归一化时，
     *    圆角处的向量比直边短一半，而圆角恰恰是最该弯的地方。
     *    `depthEffect` 给中心一点点向外的分量，让整块面读成透镜，而不是
     *    "中间平的、边上卷的"。
     *  · 色散权重的 `x*y/(hw*hh)`：按象限加权，四角 ±1、十字中线 0。
     *    这才是真实玻璃的彩边分布；按距离衰减只会在四边中点出现一条彩带。
     */
    @Language("AGSL")
    private const val REFRACT = """
uniform shader content;
uniform float2 size;
uniform float2 offset;
uniform float4 cornerRadii;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;
uniform float dispersion;
uniform float lensMode;

$SDF

float circleMap(float x) { return 1.0 - sqrt(max(0.0, 1.0 - x * x)); }

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    // coord 是图层坐标（含 padding），补回 offset 才是玻璃自己的坐标
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = radiusAt(centeredCoord, cornerRadii);

    float sd = sdRoundedRect(centeredCoord, halfSize, radius);
    // 离边缘超过折射带：完全不偏，直接取原像素。
    // [r130] lens 模式整块都是透镜，不走这个"只有边缘才弯"的早退。
    if (lensMode < 0.5 && -sd >= refractionHeight) return content.eval(coord);

    sd = min(sd, 0.0);

    // circleMap 把「离边缘的归一化距离」映射成 1-sqrt(1-x^2)：
    // 边缘斜率最大、往里迅速变平 —— 物理上就是一块边缘被磨圆的玻璃。
    float2 refractedCoord;
    float2 disperseVec;
    if (lensMode > 0.5) {
        // [r130] 凸透镜模式（给分段滑块用）。
        //
        // 上面那套 SDF 边缘内吸的位移沿法线，在**滑块中心**法线方向变化剧烈，
        // 叠上 depthEffect 后把居中的字撕成碎片（实测：18dp + 1.5 直接把
        // "胶片"二字扯断）。真凸透镜不是这样：它是**整块面的采样坐标连续
        // 向中心收缩**，中心放大最多、边缘渐弱 —— 字只是被轻轻推开、弯一下，
        // 不会断。lensMode 走这一支，SDF 那支留给大面板/顶栏。
        // 真凸透镜 = **以中心为原点的线性缩放**：采样点按比例向中心收，
        // 中心不动、越往外收得越多。没有 normalize —— normalize 在中心附近
        // 方向会突变，而那里位移最大，字就被扯成碎片（实测两次）。
        // k 由 refractionHeight 相对半短边给出，夹在 0…0.30。
        float k = clamp(
            0.5 * refractionHeight / max(min(halfSize.x, halfSize.y), 1.0),
            0.0, 0.30);
        refractedCoord = coord - centeredCoord * k;
        // [r130] 凸透镜模式**只采一次**，直接返回。
        //
        // 下面那套七点色散采样每个 eval 点用的乘数不同（1, 2/3, 1/3, 0…）。
        // 它们对"渐变背景"来说是同一片颜色，平均起来就是折射；但对**文字**
        // 来说，七个点落在字的不同位置，等于把同一个字画七遍、每遍错开一点
        // —— 真机上"校色 / 全部"变成一团撕碎的鬼影。玻璃的光彩交给外层
        // 的 specular / cornerGlow，透镜里只做干净的位移。
        float2 lmax = size - 2.0 * offset;
        return content.eval(clamp(refractedCoord, float2(0.0), lmax));
    } else {
        float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;

        float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
        // [r130] epsilon：折射带覆盖到中心时，centeredCoord 正好是 (0,0)，
        // normalize(0) 在部分驱动上返回 NaN → 中心一小块采到黑点。加一个极小量
        // 让向量恒非零，中心仍能拿到一个确定的径向方向（=凸透镜的中心放大）。
        float2 grad = normalize(
            gradSdRoundedRect(centeredCoord, halfSize, gradRadius)
            + depthEffect * normalize(centeredCoord + float2(0.001, 0.001))
        );

        refractedCoord = coord + d * grad;
        // 色散强度按象限加权：四角最强，十字中线为 0
        float dispersionIntensity = dispersion * ((centeredCoord.x * centeredCoord.y) / (halfSize.x * halfSize.y));
        disperseVec = d * grad * dispersionIntensity;
    }

    // [r123] 采样点必须**钳进图层**。
    //
    // 这是"顶栏上缘一条青↔品红的霓虹线"的根因。refractionAmount 是 96dp
    // （240px），而顶栏只有 145px 高：从边缘往里偏 240px 已经越过图层另一侧，
    // `content.eval` 读到的是**图层外面**（透明黑）。七个通道各自偏离不同的
    // 方向，越界的数量不同 → 每个通道的 alpha 不同 → 合成出来就是一条随位置
    // 变色的彩边，而且边缘半透明。
    //
    // 钳住之后，边缘最多读到图层边上的像素（物理上是"玻璃边缘吸住了最近的
    // 内容"），不会再有透明采样混进来。
    float2 lmax = size - 2.0 * offset;

    half4 color = half4(0.0);

    half4 red = content.eval(clamp(refractedCoord + disperseVec, float2(0.0), lmax));
    color.r += red.r / 3.5;
    color.a += red.a / 7.0;

    half4 orange = content.eval(clamp(refractedCoord + disperseVec * (2.0 / 3.0), float2(0.0), lmax));
    color.r += orange.r / 3.5;
    color.g += orange.g / 7.0;
    color.a += orange.a / 7.0;

    half4 yellow = content.eval(clamp(refractedCoord + disperseVec * (1.0 / 3.0), float2(0.0), lmax));
    color.r += yellow.r / 3.5;
    color.g += yellow.g / 3.5;
    color.a += yellow.a / 7.0;

    half4 green = content.eval(clamp(refractedCoord, float2(0.0), lmax));
    color.g += green.g / 3.5;
    color.a += green.a / 7.0;

    half4 cyan = content.eval(clamp(refractedCoord - disperseVec * (1.0 / 3.0), float2(0.0), lmax));
    color.g += cyan.g / 3.5;
    color.b += cyan.b / 3.0;
    color.a += cyan.a / 7.0;

    half4 blue = content.eval(clamp(refractedCoord - disperseVec * (2.0 / 3.0), float2(0.0), lmax));
    color.b += blue.b / 3.0;
    color.a += blue.a / 7.0;

    half4 purple = content.eval(clamp(refractedCoord - disperseVec, float2(0.0), lmax));
    color.r += purple.r / 7.0;
    color.b += purple.b / 3.0;
    color.a += purple.a / 7.0;

    return color;
}"""

    private val cache = HashMap<String, RuntimeShader?>()

    /**
     * 按参数缓存。**不能只按源码缓存**：uniform 挂在实例上，两块尺寸不同的
     * 玻璃共用一个实例时，后写的那次会污染先前那块 —— 表现为"顶栏的折射
     * 跑到面板里去了"。
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun refraction(
        w: Float, h: Float, offset: Float, radii: FloatArray,
        height: Float, amount: Float, depthEffect: Float, dispersion: Float,
        lensMode: Boolean = false,
    ): RuntimeShader? {
        val key = "${w}x${h}/$offset/${radii.contentToString()}/$height/$amount/$depthEffect/$dispersion/$lensMode"
        if (cache.containsKey(key)) return cache[key]
        // AGSL 在运行时编译：语法错、驱动不支持都会在这里抛。抛了就返回 null，
        // 玻璃退化成"只有模糊" —— 不能因为一次着色器编译失败让整个界面崩掉。
        val made = runCatching {
            RuntimeShader(REFRACT).apply {
                setFloatUniform("size", w, h)
                setFloatUniform("offset", offset, offset)
                setFloatUniform("cornerRadii", radii)
                setFloatUniform("refractionHeight", max(1f, height))
                // 负号：采样点向形状**内部**偏，边缘把中心的内容拉出来 ——
                // Kyant 原版的符号约定，正向会变成"吸外面"，看起来像边缘破了个洞。
                //
                // [r123] 位移还夹了"短边的一半"：顶栏只有 145px 高，96dp(240px) 的
                // 位移会直接把采样点推到图层外面（读到透明黑 → 彩边）。
                // 夹住之后，任何厚度的玻璃都不会把内容拉过自己的中线。
                val amt = amount.coerceAtMost(min(w, h) * 0.5f)
                setFloatUniform("refractionAmount", -amt)
                setFloatUniform("depthEffect", depthEffect)
                setFloatUniform("dispersion", dispersion)
                // [r130] lensMode 时 height 已直接是位移像素，不该再走 amount 那套
                // 负号/夹紧约定；这里给 shader 传一个明确标记。
                setFloatUniform("lensMode", if (lensMode) 1f else 0f)
            }
        }.onFailure {
            // 静默降级的代价是"看不出来为什么没效果"：着色器编译失败时玻璃
            // 只剩模糊，和"折射参数给太小"肉眼没法区分。写进诊断日志，
            // 用户在「更多 → 诊断日志」里能直接看到这一行。
            Diagnostics.log("liquid", "AGSL 编译失败，玻璃降级为纯模糊: ${it.message}")
        }.getOrNull()
        cache[key] = made
        return made
    }
}

/** AGSL 里允许有注解；Kotlin 端不引入 intellij 注解依赖。 */
private annotation class Language(val value: String)

/**
 * 玻璃自检（r118）。
 *
 * `liquidGlass` 的整条链路（GraphicsLayer 录制 → 坐标换算 → RenderEffect →
 * AGSL）全部在运行时才成立，而且**失败是静默的**：采样不到就退回一块填充色，
 * 和"参数给太小"在屏幕上长得一模一样。
 *
 * 这里在每块玻璃首次走通采样时记一行，最多 6 条（防止列表里几十个格子刷屏）。
 * 出问题时在「更多 → 诊断日志」里搜 `glass`，就能区分三种情况：
 *
 *  · 一行都没有 → 根本没走到采样分支（源层没挂好，或者 SDK < 31）；
 *  · 有 `eff=on` 但还是不像玻璃 → 参数问题，不是链路问题；
 *  · 有 `AGSL 编译失败` → 驱动不接受这个着色器，要换实现。
 */
private object GlassProbe {
    private val seen = HashSet<String>()
    private var count = 0

    @Synchronized
    fun once(key: String, msg: String) {
        if (count >= 6 || !seen.add(key)) return
        count++
        Diagnostics.log("liquid", msg)
    }
}
