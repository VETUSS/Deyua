package com.spektra.android

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Deyva 设计系统 · 第五代「光 / LUSTRE」（r114）
 * ==================================================================
 *
 * 前四代依次是：暗房（暖炭黑 + 琥珀 + 相纸边）→ 仪器（中性黑 + 无色相 +
 * 裁切标记）→ 次级界面重排 → 工单（纯黑 + 朱红 + 全直角 + 编号栅格）。
 *
 * 第四代之后我已经没有方向了：每一代都在"更像仪表 / 更像印刷品"上加码，
 * 结果是界面越来越硬、越来越冷、越来越像一张贴在屏幕上的表格。用户连说
 * 四遍"粗糙、像 AI 做的"，因为我一直在**降低材质的真实感**，而高级感恰恰
 * 来自材质 —— 有厚度、有受光、有边缘。
 *
 * 这一代换到 iOS 26 / Halide Mark III 的语言：**Liquid Glass**。
 * 四条规则，每条都是对上一代的反转：
 *
 *  1. **圆角回来，而且是连续的。** 上一代把圆角当"廉价感"的来源全部归零；
 *     其实廉价的是**小圆角**（4dp 像没做完）和**不一致的圆角**。现在是
 *     28（sheet）/ 20（card）/ 16（玻璃条）/ 14（按钮）/ 100（胶囊）
 *     五档，且同一层级永远用同一档。
 *  2. **面是有厚度的。** 界面里没有"平涂的矩形"：每一块面都由三层构成 ——
 *     半透明填充 + **上缘亮、下缘暗**的 1px 描边 + 外投影。这三层缺一层，
 *     面就会塌成色块。这是"高级"和"简陋"的全部差别所在。
 *  3. **控件浮在照片上。** 上一代切成"顶栏 / 照片 / 面板"三条硬边；
 *     现在照片是底，顶栏与面板是**浮起来的玻璃**，四周留缝，照片从缝里
 *     透出来。层级靠留白和阴影，不靠分割线。
 *  4. **一个暖色，只标"当前"。** 琥珀 #FFB43D 只出现在：激活的页签胶囊、
 *     打开着的开关、主按钮、正在进行的进度。它不用于"可选中的东西"——
 *     那些只用亮度和面高。
 *
 * 排版也反过来了：上一代每个标签都挂 1.2~2.4 字距（那是"说明书"的语汇），
 * 这一代字距归零，**层级全部交给字号和字重**。
 */
/**
 * 系统栏（状态栏 / 导航栏）的底色。
 *
 * [light] 必须**等于舞台纸**（Dv.stage），不能等于 app 底（Dv.root）。
 * 状态栏是系统画的一条实心色块，它下面紧挨着的就是舞台纸 —— 两个值差 6 个
 * 色阶，屏幕上就是一条横贯全宽的色差带（用户原话："状态栏和 logo 那一条的
 * 颜色不一样"）。r121 到这里用的是 Dv.root，正好差那一档。
 *
 * [dark] 给观片台用：灯箱是黑的，米白的系统栏悬在它上面像一道白框。
 */
object SysBar {
    /** 浅色界面用的栏色：v2.5 规格 §3 取全局 bg（夜 #141416 / 日 #F4EFE9）。 */
    val light: Int get() = Dv.root.toArgb()
    val dark: Int = 0xFF000000.toInt()
}

/** 从 Compose 的 Context 里刨出宿主 Activity（ContextWrapper 可能套了好几层）。 */
internal fun Context.dvActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * 系统栏跟随当前界面「翻色」。
 *
 * [r123] 系统栏颜色是**窗口级**的，它不属于任何一个 Composable —— 所以进黑界面
 * 必须显式改黑、退出时必须显式还成舞台纸色。少写一处，用户看到的就是
 * 「黑画面上压了一道白框」。这一版里被指出的两处（观片台、相册大图）都栽在
 * 同一个前提上：以为"内容铺满整屏"就等于"系统栏也跟着变"。并不会。
 *
 * 参数拆成两个是必要的：相册大图上下并不对称 —— 顶上是纯黑画面，底下还压着
 * 一条米白的悬浮工具条。两处都取同一个值，必然有一头接错色。原则是**各端
 * 跟自己挨着的那块内容同色**，接缝才消失。
 *
 * [statusDark]/[navDark] 为 true 取 SysBar.dark、图标转白；false 反过来。
 * 退出时还原成亮色 —— 亮色是本 App 的主态。
 *
 * r123.1：只还原**自己**动过的那一次。
 *
 * 页面之间是叠着的，而且都带退场动画（PageOverlay 的 fadeOut + scaleOut）。场景是
 * 这样：相册 → 点「观片台」，`showGallery` 先变 false，观片台立刻进场，但相册那一层
 * 还要再活 150~240ms 才被移出组合。它一移出，它那个 `onDispose` 就把系统栏还原成
 * 米白 —— 正好盖在刚进场的观片台上。于是"观片台是黑的、状态栏是米白"照旧，
 * 而我这边明明写了黑。
 *
 * 所以这里给每次调用一个 token，只记住"最后来的那一位"；谁被销毁时如果已经
 * 不是它，就什么都不做。真正的交还发生在**最后一个**黑界面退出时。
 */
@Composable
fun DvSysBars(statusDark: Boolean, navDark: Boolean = statusDark) {
    val ctx = LocalContext.current
    val token = remember { Any() }
    DisposableEffect(Unit) {
        SysBarOwner.current = token
        onDispose {
            if (SysBarOwner.current === token) {
                SysBarOwner.current = null
                val w = ctx.dvActivity()?.window
                val ctl = w?.let { WindowCompat.getInsetsController(it, it.decorView) }
                @Suppress("DEPRECATION") w?.statusBarColor = SysBar.light
                @Suppress("DEPRECATION") w?.navigationBarColor = SysBar.light
                ctl?.isAppearanceLightStatusBars = true
                ctl?.isAppearanceLightNavigationBars = true
            }
        }
    }
    // [r171.9.9] 把主题也纳入 key：从观片台/相册返回主界面后，SysBarOwner 被
    // 上一层的 onDispose 清成 null；这时主界面的 statusDark 没变，LaunchedEffect
    // 不会重跑，状态栏就停在上一层留下的颜色。用户再切明/夜主题时，虽然
    // statusDark 变了，但 owner 检查（current !== token）会直接 return —— 
    // 于是"下半屏已切夜色、状态栏还是白的"。这里在 owner 为空时重新认领。
    LaunchedEffect(statusDark, navDark, DvTheme.night.value, DvTheme.blend.value) {
        if (SysBarOwner.current == null) SysBarOwner.current = token
        if (SysBarOwner.current !== token) return@LaunchedEffect
        val w = ctx.dvActivity()?.window
        val ctl = w?.let { WindowCompat.getInsetsController(it, it.decorView) }
        ctl?.isAppearanceLightStatusBars = !statusDark
        ctl?.isAppearanceLightNavigationBars = !navDark
        // [v2.5 规格 §3] 状态栏底色取 bg（夜 #141416 / 日 #F4EFE9），
        // 含 300ms 过渡插值；日色主题的黑灯箱仍用 SysBar.dark。
        @Suppress("DEPRECATION")
        w?.statusBarColor = if (statusDark)
            (if (DvTheme.night.value) Dv.root.toArgb() else SysBar.dark) else SysBar.light
        @Suppress("DEPRECATION")
        w?.navigationBarColor = if (navDark) SysBar.dark else SysBar.light
    }
}

/** 当前"拥有"系统栏色的那一层。见 DvSysBars 的说明。 */
private object SysBarOwner {
    @Volatile var current: Any? = null
}

/**
 * 全局明/夜主题（r171.9.8）。
 *
 * 原来 Dv 的颜色是写死的深色常量，App 只有夜色一套。现在把 Dv 的颜色改成
 * getter：读的时候按 [night] 取对应色板，Composable 里读取会自动订阅，
 * 切换一次全界面跟着重组 —— 几百处 `Dv.label1` 调用点一个都不用改。
 *
 * 持久化沿用相机页 cam_prefs 的惯例，另开一个 ui_prefs，不影响相机皮肤。
 */
/** 开源字体切换状态（Barlow Semi Condensed + Glow Sans SC Condensed，OFL 1.1）。 */
object OssFont {
    val mode = mutableStateOf("default")
}

object DvTheme {
    val night = mutableStateOf(true)   // 默认夜色，与现状一致

    /**
     * 主题交叉淡入的连续插值：1f = 夜色，0f = 日光。
     *
     * 改版规格 §7 要求主题切换 300ms 交叉淡入。这里不用 Crossfade 包住整棵
     * UI 树：[night] 是全局单例布尔量，Dv 的色值 getter 和几百处调用点都在
     * 组合外直接读它，不可能在同一帧里同时维持两套相反的主题。改为让 [blend]
     * 在 300ms 内按 Motion.glide 从 1 走到 0（或反向），Dv 的每个色值 getter
     * 在两端色板间做 lerp —— 全界面一次连续淡入，调用点一行都不用动。
     */
    val blend = mutableStateOf(1f)
    private var prefs: android.content.SharedPreferences? = null

    /** MainActivity.onCreate 调一次，读取持久化选择。 */
    fun init(ctx: android.content.Context) {
        if (prefs != null) return
        prefs = ctx.getSharedPreferences("ui_prefs", android.content.Context.MODE_PRIVATE)
        night.value = prefs!!.getBoolean("nightUi", true)
        blend.value = if (night.value) 1f else 0f
    }

    fun toggle() {
        val next = !night.value
        night.value = next
        prefs?.edit()?.putBoolean("nightUi", next)?.apply()
        val from = blend.value
        val to = if (next) 1f else 0f
        if (from == to) return
        // 第 1 轮裁定 1.a：系统「减少动态」时直接跳到目标值、时长归 0。
        if (Motion.reduce) {
            blend.value = to
            return
        }
        val ease = Motion.glide
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 300L
            addUpdateListener { a ->
                blend.value = from + (to - from) * ease.transform(a.animatedFraction)
            }
            start()
        }
    }
}

/** 夜 / 日色板的 300ms 连续插值（DvTheme.blend = 1 夜、0 日）。 */
internal fun dvTone(day: Long, night: Long): Color =
    lerp(Color(day), Color(night), DvTheme.blend.value)

object Dv {
    // ==================================================================
    // 面（r121：整代翻亮）。
    //
    // 前六代都是暗底，理由是"让照片成为唯一亮的东西"。这个理由在**单张
    // 照片的浏览**里成立，但这一版的重点是液态玻璃：暗底上玻璃只有一道
    // 边缘亮线可看，因为背后是一片黑，折射没有内容可弯。亮底（米白纸）
    // 完全相反 —— 玻璃是**一块白色的、半透的、有厚度的东西压在纸上**，
    // 投影、白边、折射三样同时成立，这才是 iOS 26 在浅色下的样子。
    // ==================================================================
    // [r171.9.92] 日光色板整体降一档眩光：原 #F7F4EC 舞台 + #FFFFFF 纯白面板在
    // 高亮度屏上刺眼（"日光模式这个白有点太刺眼了"）。改成纸白阶梯：舞台
    // #EDE8DE → 面板 #F6F2E9 → 抬起 #FAF7F0，靠"纸的层次"而不是"纯白"分层；
    // 同时 strict 保持 4.5:1 正文对比（ui-ux-pro-max: Contrast Readability）。
    // [r171.9.95] 「暗房余温 / Amber Halide」：r94 把色板抽成黑白灰 + 冷白顶光，
    // 用户指出「胶片是有温度的，黑白不等于审美」。这一版保留 r94 的结构提纯
    // （零拉丝、零五金堆砌、排印作主角），把**温度**还给光与片基：
    //   · 夜色 = 暗房安全灯下的暖炭片基（#15100C → #3B2D22），不是中性墨黑；
    //   · 日光 = 未漂白银盐相纸（#F3E9D9 → #FFF8ED），不是档案冷白；
    //   · 强调 = 安全灯琥珀回归（#E9A444 / #E09A3A），辅色改为显影铜橙与暖橄榄，
    //     剔除冷雾青；所有文字/图形对比度按 WCAG AA 实算通过。
    // [v2.5 规格 §3] 整机皮肤色板：夜 / 日严格取规格数值
    val bg: Color get() = dvTone(0xFFF4EFE9, 0xFF141416)
    val stage: Color get() = dvTone(0xFFF1EBE5, 0xFF171719)         // 舞台：浅灰纸 / 深石墨
    val root: Color get() = bg                                       // app 底：与 SysBar.light 同色
    val panel: Color get() = dvTone(0xFFE8E1DA, 0xFF262527)         // 面板 / 表
    val panelRaised: Color get() = dvTone(0xFFE7E0D9, 0xFF313031)   // 抬起一级 = panelTop
    val panelTop: Color get() = panelRaised
    val topbar: Color get() = dvTone(0xFFE9E6E3, 0xFF3D3C3F)
    val raisedHigh: Color get() = dvTone(0xFFE7E0D9, 0xFF313031)    // 抬起两级
    val separator: Color get() = dvTone(0xFFC9C0B8, 0xFF4A484A)     // track
    val track: Color get() = separator
    val exportOrange: Color get() = Color(0xFFD9632B)
    val pointer: Color get() = dvTone(0xFFD9632B, 0xFFE0662A)
    val label4: Color get() = dvTone(0xFF9A918A, 0xFF77726E)        // 只用于图形，永远不要用它写字

    // ---- 玻璃层：叠在纸上的半透明白 ----
    //
    // 亮底上"玻璃"的主语变成了**填充**：一块白度 70% 左右、把背后内容乳浊
    // 掉、只在边缘露出一点点折射的东西。边缘光反而退到第二位 —— 白玻璃的
    // 白边在白纸上是看不见的，看得见的是**投影**和**下缘的内阴影**。
    // [r171.9.96] 玻璃并回暖色温：全部改为暖白，避免在银盐纸底上泛冷灰。
    val glassThin = Color(0x12FFF3DF)
    val glassRegular = Color(0x1EFFF3DF)
    val glassBar = Color(0x26FFF3DF)
    val glassHighlight = Color(0x33FFF3DF)

    /**
     * 面的四档（r115 / r121 翻亮）。
     *
     * 亮底上这四档的**方向反过来了**：暗底靠"更亮的填充"表示抬升，亮底靠
     * "更白 + 更深的投影"。所以：
     *
     *  · [sunken]  槽 / 轨：比纸暗一格（黑 4.5%）
     *  · [flat]    普通卡片：白 70%
     *  · [raised]  抬起一级：纯白
     *  · [active]  按下：纸被压暗一格（黑 9%）
     *
     * 唯一不能机械照搬的是拿它**当颜色用**的地方（图形灰）：0.09 的黑在米白
     * 上等于看不见。那些地方应该用 [label4]。
     */
    object Surface {
        val sunken: Color get() = dvTone(0x0A000000, 0x0DFFFFFF)
        val flat: Color get() = dvTone(0x0F000000, 0x12FFFFFF)
        val raised: Color get() = dvTone(0x17000000, 0x1CFFFFFF)
        val active: Color get() = dvTone(0x1F000000, 0x26FFFFFF)
    }

    /** 描边的两档：静置 / 选中。亮底上的描边是**深色**的。 */
    object Edge {
        val idle: Color get() = dvTone(0x1F000000, 0x1AFFFFFF)
        val live: Color get() = dvTone(0x3D000000, 0x38FFFFFF)
    }

    /** 投影的三档。亮底上阴影是"浮起"的主要证据，必须比暗底更深、更散。 */
    object Elev {
        val card = 12.dp
        val sheet = 34.dp
        val float = 44.dp
    }

    // ---- 文字：深焙褐 → 三级暖灰褐（亮底语义）----
    val label1: Color get() = dvTone(0xFF2A2521, 0xFFEFE9E2)
    val label2: Color get() = dvTone(0xFF6F655C, 0xFFA9A39D)
    val label3: Color get() = dvTone(0xFF9A918A, 0xFF77726E)
    val label: Color get() = label1
    val paper: Color get() = dvTone(0xFFE8E1DA, 0xFF262527)

    // ---- 信号：暗房安全灯琥珀，只标「当前值 / 刻线 / 主操作」 ----
    //
    // r171.9.95：r94 的旧铜 #C5A16B 在低饱和下读起来是灰冷的金属，没有胶片温度。
    // 回到安全灯琥珀 #E9A444 / #E09A3A：它仍只落在当前值与主操作上，不铺满界面，
    // 但一束暖光已经足够让整套片基显出温度。辅色去冷雾青，改显影铜橙与暖橄榄。
    val accent: Color get() = dvTone(0xFFB8501C, 0xFFC8551F)
    /** 压在琥珀实底上的深焙字（AA 7.6~8.4:1），白底一律禁止 */
    val accentInk: Color get() = Color(0xFF241407)
    val accentSoft: Color get() = accent.copy(alpha = 0.16f)
    val accentDim: Color get() = accent.copy(alpha = 0.09f)
    val orangeLight: Color get() = dvTone(0xFF8F461F, 0xFFD8834F)
    val blue: Color get() = dvTone(0xFF6C5932, 0xFFBCA37B)
    val green: Color get() = dvTone(0xFF2F6E42, 0xFF9CC78A)
    val red: Color get() = dvTone(0xFFB33B2B, 0xFFE57A62)           // 失败 / 破坏性

    // ---- r172 新色板语义别名（DESIGN.md 2026-12-18）----
    /** 次级信息：暖橄榄金，不用冷雾青 */
    val secondary: Color get() = blue
    /** 第三层强调：铜橙 */
    val tertiary: Color get() = orangeLight
    /** 文字专用琥珀：实色 accent 在相纸底只有 ~2:1，禁止写字 */
    val accentText: Color get() = dvTone(0xFFB8501C, 0xFFE8783A)
    /** 铭牌衬线：片名/卷名专用 */
    val nameSerif get() = serif

    // ---- 圆角：五档，按层级，不按心情 ----
    val rSheet = 28.dp    // 底部表 / 浮层面板
    val rCard = 20.dp     // 卡片
    val rGlass = 16.dp    // 屏级玻璃条
    val rBtn = 14.dp      // 按钮 / 输入框
    val rTile = 12.dp     // 缩略图 / 方格
    val rChip = 100.dp    // 胶囊（真圆角，不是 999 的近似）

    // ---- 间距 ----
    object Space {
        val xxs = 4.dp
        val xs = 8.dp
        val s = 12.dp
        val m = 16.dp
        val l = 24.dp
        val xl = 32.dp
        /** 页面左右外边距（卡片内部的内容边距） */
        val gutter = 16.dp
        /** 浮动层的四周留缝：这个值决定"浮"读不读得出来，别改小 */
        val float = 8.dp
    }

    // ---- 排版：六档，字距全部归零 ----
    object Type {
        val micro = 11f      // 图注 / 单位
        val label = 12f      // 次要信息
        val body = 14f       // 正文 / 参数名（13 → 14：iOS 正文就是 17pt 的 0.82）
        val title = 17f      // 行标题 / 页签
        val page = 26f       // 屏级标题 / 片名
        val display = 40f    // 大读数（EV、进度数字）
    }

    /** Barlow Semi Condensed：窄体仪表数字 / 参数读数（OFL 1.1） */
    val sansBarlow = FontFamily(
        Font(R.font.barlow_regular, FontWeight.Normal),
        Font(R.font.barlow_semibold, FontWeight.SemiBold),
    )
    /** Glow Sans SC Condensed：窄体中文正文（OFL 1.1） */
    val sansGlow = FontFamily(
        Font(R.font.glow_sans_sc_condensed_regular, FontWeight.Normal),
        Font(R.font.glow_sans_sc_condensed_medium, FontWeight.Medium),
    )
    /** 默认正文随「开源组件」页的字体开关切换；关闭时保持系统无衬线。 */
    val sans @Composable get() =
        if (OssFont.mode.value == "barlow_glow") sansGlow else FontFamily.SansSerif
    /** 读数与刻度的等宽位：开启开源字体后换成 Barlow Semi Condensed。 */
    val mono @Composable get() =
        if (OssFont.mode.value == "barlow_glow") sansBarlow else FontFamily.Monospace
    /**
     * 衬线（r136）。**只给片名用**。
     *
     * 面板里除了片名，其余全是无衬线（参数名）和等宽（读数）。片名是唯一一处
     * "这支片叫什么"的信息，它要用第三种字体才能一眼分出来 —— 就像胶片盒上
     * 印的是品牌字的衬线，旁边贴的感光度标签是打字机字。
     *
     * ## 为什么打包（r136.1）
     *
     * 上一版用的是系统 `FontFamily.Serif` + 中文 fallback。英文片名（Portra 400、
     * Velvia 100）落在 Noto Serif 上，看着是对的；可只要后面跟中文，比如
     * "Portra 800 · Push 1 增感"、"Portra 160NC · 自然色"，那一截就掉回系统
     * 无衬线 —— **一个字里两种字体**，比整行无衬线更难看。所以字体随包分发，
     * 用户也明确说过"包大小不做任何限制"。
     *
     * ## r137：思源宋体 → 朱雀仿宋
     *
     * 用户要"更有个性的字体"。思源宋体是**标准宋体**：端正、无性格，它对标的是
     * 印刷正文字，放在这里就是"又一个标题"。换成仿宋之后字形是瘦长的，横画细、
     * 竖画略粗、起笔收笔带斜切 —— 那是**制版/说明书的字**，不是正文的字。
     * 放在胶片名上，读起来像一张老式樣本卡而不是 App 的标题。
     *
     * 代价：仿宋只有一个 Regular，SemiBold 会让系统合成假粗（笔画会糊成一片，
     * 仿宋最怕这个）。所以片名的 fontWeight 跟着降到 Normal，靠字号撑气场。
     *
     * 子集：拉丁 + 中英标点 + CJK 基本区（字符集 12882 字里保留能用到的），
     * 8.1MB。没有裁成"只含片名那几十个字"—— 加一支新胶片就静默掉回系统字体。
     *
     * 许可 SIL OFL 1.1，基于 Zhuque Fangsong 子集化后改名分发（OFL 要求
     * Modified Version 不得沿用原名），全文见 assets/notices/OFL-1.1.txt。
     */
    val serif = FontFamily(
        Font(R.font.deyva_serif, FontWeight.Normal),
    )
    const val TABULAR = "tnum"
}

// ================================================================ 叠色

/**
 * 亮色界面的两个方向（r121）。
 *
 * 翻亮之后，"描边 / 分隔 / 阴影"全部要换方向 —— 暗底上它们是一点白，
 * 亮底上它们是一点黑。全仓几百处 `Color.White.copy(alpha = …)` 里，凡是
 * 表示"提亮"的都得走这里，凡是表示"压暗"的走 [lo]。写死颜色的地方会
 * 在米白底上直接消失（白 6% 的白底 = 看不见），这是翻亮最容易漏的一类。
 */
fun hi(alpha: Float): Color = Color.White.copy(alpha = alpha)
fun lo(alpha: Float): Color = Color.Black.copy(alpha = alpha)

/** r171.9.95 暗房暖光常量：所有材质层的「白」与「影」都有色温，不再用纯白/纯黑。 */
private val WarmIvory = Color(0xFFFFF1D6)
private val WarmUmber = Color(0xFF4A2E16)

// ================================================================ 材质

/**
 * 玻璃面（r114 / r121 翻亮）。
 *
 * ## 亮底上的三层
 *
 * 1. **填充**：[fill]，白度 60~70%。亮底上这是玻璃的主体 —— 它把背后压成
 *    一层乳白，内容还在，但被"过了一遍玻璃"。
 * 2. **描边**：上缘 white 亮、下缘 [edge] 暗。**亮底上主角是下缘那道深线**：
 *    白边在白纸上看不见，深边才把"这里有一层厚度"说出来。
 * 3. **内侧顶雾**：从上一道更亮一点的白，模拟玻璃表面反射天光。
 *
 * 外投影由调用方用 [Modifier.shadow] 加 —— 亮底上影子是浮起的**主要**证据。
 */
fun Modifier.glass(
    radius: Dp = Dv.rGlass,
    fill: Color = Dv.glassRegular,
    rimTop: Float = 0.55f,
    rimBottom: Float = 0.10f,
    topHaze: Float = 0.20f,
): Modifier = this
    .clip(RoundedCornerShape(radius))
    .drawBehind {
        val r = CornerRadius(radius.toPx())
        drawRoundRect(fill, cornerRadius = r)
        if (topHaze > 0f) {
            drawRoundRect(
                Brush.verticalGradient(
                    0f to WarmIvory.copy(alpha = topHaze),
                    1f to Color.Transparent,
                    endY = size.height * 0.34f,
                ),
                cornerRadius = r,
            )
        }
        // 上缘暖白受光、下缘暖褐沉影 —— 一道垂直线性渐变同时给出两个方向
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to WarmIvory.copy(alpha = rimTop),
                0.55f to WarmUmber.copy(alpha = (rimTop + rimBottom) * 0.06f),
                1f to WarmUmber.copy(alpha = rimBottom),
            ),
            cornerRadius = r,
            style = Stroke(width = 1.dp.toPx()),
        )
        // [r171.9.95] 暖钨丝光方向保留；r94 已删横纹与内沿叠环。
    }

/**
 * 不透明卡片面（r114 / r121 翻亮）。
 *
 * 和 [glass] 同一套三层结构，但填充是实色（暖白）。用在需要"绝对可读"的
 * 表面：列表行、输入框、选中格。亮底上实色面和白玻璃几乎同色，所以这里
 * 靠的是**一圈极淡的深边 + 调用方的投影**来分层。
 */
fun Modifier.cardSurface(
    radius: Dp = Dv.rCard,
    fill: Color = Dv.panel,
    rimTop: Float = 0.03f,
    rimBottom: Float = 0.09f,
): Modifier = this
    .clip(RoundedCornerShape(radius))
    .drawBehind {
        val r = CornerRadius(radius.toPx())
        drawRoundRect(fill, cornerRadius = r)
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to WarmIvory.copy(alpha = rimTop),
                1f to WarmUmber.copy(alpha = rimBottom),
            ),
            cornerRadius = r,
            style = Stroke(width = 1.dp.toPx()),
        )
        // [r171.9.95] 一道暖发丝边，零纹理。
    }

/**
 * 凹槽（r122）。
 *
 * 亮底上的"凹"和"凸"必须靠**边的方向**区分，而且两者正好相反：
 *
 *   · 凸起的面（卡片、胶囊、按钮）：上缘白、下缘黑。
 *   · 凹陷的槽（分段控件的槽、滑杆的轨）：**上缘黑、下缘白**。
 *
 * 这一条以前没有统一的地方 —— [UnderlineTabs] 的槽用的是 `Surface.sunken`
 * 平涂，边上还画了一道 `rimBottom` 的黑线，等于"凹槽配了凸起的边"，读起来
 * 就是一块灰色的板。现在槽统一走这里：填充比纸暗一档、上缘压深、下沿受光。
 */
fun Modifier.glassWell(
    radius: Dp = Dv.rCard,
    // [r134] 0.055→0.015：槽底更透、更浅。原来叠在米白纸上仍是一层"灰白"，
    // 用户觉得托条太白了。降到 1.5% 黑，几乎只靠上缘阴影和下沿白边表达凹感，
    // 下层纸色基本透出来。
    fill: Color = WarmUmber.copy(alpha = 0.025f),
    depth: Float = 0.06f,
): Modifier = this
    .clip(RoundedCornerShape(radius))
    .drawBehind {
        val r = CornerRadius(radius.toPx())
        drawRoundRect(fill, cornerRadius = r)
        // 槽内上缘的阴影：暖光射进洞里，第一段一定最暗
        drawRoundRect(
            Brush.verticalGradient(
                0f to WarmUmber.copy(alpha = depth),
                1f to Color.Transparent,
                endY = size.height * 0.42f,
            ),
            cornerRadius = r,
        )
        // 边：上深下暖白
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to WarmUmber.copy(alpha = depth),
                0.72f to Color.Transparent,
                1f to WarmIvory.copy(alpha = 0.65f),
            ),
            cornerRadius = r,
            style = Stroke(width = 1.dp.toPx()),
        )
        // [r171.9.95] 凹槽收净：只留上深下浅一道暖受光。
    }

/**
 * 玻璃珠（r123）：面板里所有**可点的胶囊 / 行 / 方格**。
 *
 * 上一代这些控件走 [glass]，那是"一块平的半透明白 + 一道边" —— 在米白面板上，
 * 平的东西和不平的东西只差 5% 的白，用户的原话是"玻璃效果太少了，要做出玻璃的
 * 质感"。
 *
 * 亮底上的"玻璃质感"由**四层**叠出来，缺一层就塌成色块：
 *
 *  1. **上亮下暗的填充**。同一块玻璃，受光面比背面亮。上下差 20~30 个点的白度，
 *     眼睛立刻读成"有厚度"，而不是"一个矩形"。
 *  2. **顶面反光**。上半 40% 一道柔白。它是光源方向的证据 —— 玻璃顶面永远比
 *     侧面亮。
 *  3. **下缘内侧阴影**。玻璃压在纸上，靠下的内侧一定暗一档，因为光要穿过整块
 *     玻璃。没有这一层，珠子会像"浮着的白纸"。
 *  4. **外缘：上白下深**。白边负责"倒角受光"，深边负责"玻璃和纸之间有缝"。
 *
 * 投影由调用方给（`Modifier.shadow`）—— 这是第五层，也是最容易被忽略的一层：
 * 米白底上，"浮起"只有影子能说。
 */
fun Modifier.glassBead(
    radius: Dp = Dv.rChip,
    selected: Boolean = false,
    /**
     * [r135] 浮起高度。**必须走这个参数，不要再在外面套 `Modifier.shadow`。**
     *
     * 原因（真机两次复现的同一个 bug）：`Modifier.shadow` 是把阴影画在节点的
     * **绘制内容下面**，只要节点自身是半透明的，那团阴影就会**从里面透出来**，
     * 变成一个内缩的暗色圆角矩形 —— 也就是用户看到的"每个选项里面都有一个
     * 长方形的框框"。r125.4 当时以为是"Liquid tint 二次合成"，其实一直是它；
     * 当时把底色改成不透明盖住了，r134 为了"透明玻璃"改回半透明就又冒出来。
     *
     * 这里改成**环形软影**：由外向内若干圈 `Stroke`，圈宽等于外扩量，于是每圈
     * 的内边界都正好贴在形状边界之外 —— 阴影只出现在外侧，内部永远是干净的
     * 玻璃。代价是它没有平台阴影那么"物理"，但在米白纸上看不出差别。
     */
    elevation: Dp = 0.dp,
): Modifier = this
    .ringShadow(radius, elevation)
    .clip(RoundedCornerShape(radius))
    .drawBehind {
        val r = CornerRadius(radius.toPx())
        val w = size.width
        val h = size.height
        // [r125.4] 不透明填充 + 边缘受光。
        //
        // 真机四轮诊断（红/透明/单层半透/多层）唯一确定的事实：只要这一层是
        // **半透明**，Liquid 的 tint 就会在文字区叠出第二个白矩形 —— 那个
        // "胶囊里的小方块"。改成不透明底色后它是**一层**，不会再叠出边界。
        //
        // 底色用 Dv.panelRaised 附近的暖白（不是纯白），顶面沿圆角受一道很淡的
        // 白光，下缘压一道灰影。玻璃的"厚"由这三样加外部投影读出来，
        // 而没有半透明带来的二次合成。
        // [r134] 不透明填充 → 半透明玻璃。
        //
        // r125.4 当时为修"胶囊里叠出小方块"，把底色改成了不透明（White / F7F3EB）。
        // 那个 bug 的成因是 glassBead 叠在 liquidGlass 的 tint 上二次合成；而
        // ActionRow/ActionCell（关于/更多界面的选项块）只走 glassBead、没有再叠
        // liquidGlass，所以改回半透明不会复现。用户要"关于界面选项是透明玻璃块"，
        // 现在底色用 ~40% 白，透出下层玻璃与 scrim，材质从"贴纸"回到"玻璃"。
        // 上下明暗差保留（上亮下暗仍是玻璃厚度的来源）。
        drawRoundRect(
            if (selected) Color(0xCCFFF3DF) else Color(0x80FFF3DF),
            cornerRadius = r, size = Size(w, h),
        )
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to WarmIvory.copy(alpha = 0.55f),
                1f to Color.Transparent,
                startY = 0f, endY = h * 0.40f,
            ),
            cornerRadius = r, size = Size(w, h),
        )
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                1f to WarmUmber.copy(alpha = if (selected) 0.055f else 0.065f),
                startY = h * 0.66f, endY = h,
            ),
            cornerRadius = r, size = Size(w, h),
        )
        // [r128] 斜向高光：光从左上进来，右下就该暗下去。r171.9.95 光色改暖钨丝。
        drawRoundRect(
            brush = Brush.linearGradient(
                0f to WarmIvory.copy(alpha = 0.16f),
                0.42f to WarmIvory.copy(alpha = 0.03f),
                1f to Color.Transparent,
                start = Offset(0f, 0f),
                end = Offset(w * 0.92f, h * 0.85f),
            ),
            cornerRadius = r, size = Size(w, h),
        )
        // [r128] 端头反光：左右两个圆角各一小块聚光。
        if (w > h * 1.15f) {
            val rad = maxOf(h * 0.72f, 1f)
            val cy = h * 0.42f
            for (cx in listOf(r.x.coerceAtMost(w * 0.5f), w - r.x.coerceAtMost(w * 0.5f))) {
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to WarmIvory.copy(alpha = if (selected) 0.30f else 0.22f),
                        0.6f to WarmIvory.copy(alpha = 0.05f),
                        1f to Color.Transparent,
                        center = Offset(cx, cy),
                        radius = rad,
                    ),
                    radius = rad,
                    center = Offset(cx, cy),
                )
            }
        }
        // [r171.9.95] 玻璃珠提纯：暖光、零拉丝、零内沿叠环。
    }

/**
 * [r135] 环形软影 —— **替代 `Modifier.shadow` 用在半透明玻璃上**。
 *
 * 平台阴影（`Modifier.shadow`）画在节点的绘制内容**下面**。节点只要有一点
 * 透明，那团阴影就会从里面透出来，变成一圈内缩的暗色圆角矩形 —— 用户看到
 * 的就是"每个选项里面都有一个长方形的框框"。玻璃越透明越明显。
 *
 * 这里换成由外向内若干圈 `Stroke`：每圈的外扩量等于圈宽，于是每圈的内边界
 * 都落在形状边界之外。阴影因此**永远只在外侧**，内部保持干净的玻璃。
 *
 * 用 `drawBehind` 画，所以它会跟着 `graphicsLayer` 的 translation/scale 一起
 * 走（分段控件那枚滑块正是这么用的）。
 */
fun Modifier.ringShadow(radius: Dp, elevation: Dp): Modifier = this.drawBehind {
    val e = elevation.toPx()
    if (e <= 0.5f) return@drawBehind
    // 6 圈：最外最淡、最内最实；整体往下偏 30%，光从上方来。
    val steps = 6
    val dy = e * 0.30f
    val r0 = radius.toPx()
    for (i in steps downTo 1) {
        val t = i / steps.toFloat()                 // 1.0 → 0.167
        val grow = e * t                            // 外扩量 = 环宽
        drawRoundRect(
            color = WarmUmber.copy(alpha = 0.055f * (1.30f - t)),
            topLeft = Offset(-grow, -grow + dy),
            size = Size(size.width + grow * 2f, size.height + grow * 2f),
            cornerRadius = CornerRadius(r0 + grow),
            // 环宽取 grow ⇒ 内边界恰好落在原形状边界外 grow/2，不会盖到内部。
            style = Stroke(width = grow),
        )
    }
}

/**
 * 平整的亮面（r122）：分段控件里那枚滑动的指示器。
 *
 * 它不是玻璃（玻璃会透出底下的槽，反而和槽糊成一片），它是一块**白瓷片**：
 * 纯白 + 左上角一点高光 + 下缘一道影子。这样它和凹槽的关系一眼就读得出来 ——
 * 一块实体躺在凹槽里。
 *
 * [r129] 分段控件的指示器已经换成 [liquidSlab]（用户要"拖动时玻璃在里面滑"
 * 的效果），这一支保留给"必须完全不透"的小亮面。
 */
fun Modifier.whiteSlab(radius: Dp = Dv.rBtn): Modifier = this
    .clip(RoundedCornerShape(radius))
    .drawBehind {
        val r = CornerRadius(radius.toPx())
        drawRoundRect(Color.White, cornerRadius = r)
        drawRoundRect(
            Brush.linearGradient(
                0f to Color.White,
                0.55f to Color.White.copy(alpha = 0.0f),
                1f to Color.Black.copy(alpha = 0.05f),
                start = Offset(0f, 0f),
                end = Offset(size.width * 0.6f, size.height),
            ),
            cornerRadius = r,
        )
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.07f),
                0.5f to Color.Transparent,
                1f to Color.Black.copy(alpha = 0.06f),
            ),
            cornerRadius = r,
            style = Stroke(width = 1.dp.toPx()),
        )
    }

/**
 * 液态玻璃指示器（r129）：分段控件里那枚**能被拖动**的白块。
 *
 * ## 为什么不是 [glassBead]
 *
 * glassBead 是"按钮"：它不透明、四层体积、投影 5dp —— 因为它要在一张不动的
 * 面板上被认出来。指示器的处境正相反：它躺在一条凹槽里，并且**一直在动**。
 * 对它有意义的不是"比周围更凸"，而是"它是一块透镜"：
 *
 *  1. **半透明主体**。槽的暗色从下面透上来，所以玻璃中心比两端略暗 ——
 *     这正是真玻璃压在深色槽上的样子。全白会读成"一张白纸条"。
 *  2. **顶面受光带**。上半段一道柔白，给出光源方向。
 *  3. **下缘内侧阴影**。光穿过整块玻璃后才到背面，靠下一定暗一档。
 *  4. **移动高光**（关键）。高光的位置由 [sheen] 给，单位是**本块局部坐标**；
 *     调用方按"光在屏幕空间里不动"算出局部位置 —— 于是玻璃滑过去时，
 *     亮斑从一端扫到另一端。这是"滑动"这件事唯一能看出玻璃的通道。
 *     拖动时 [wet] 抬高亮斑强度，读作"被手指按住、按出了水光"。
 *
 * 不画 1dp 描边：r126 的白线事故就是描边在等值色边界上被拉成一条横贯的线。
 * 边缘一律用**填充带**表达（和 glassBead 同一套结论）。
 */
fun Modifier.liquidSlab(
    radius: Dp = Dv.rBtn,
    /** 高光中心在本块局部坐标里的 x（px）。返回远小于 0 表示不画。 */
    sheen: () -> Float = { -1e5f },
    /** 0…1：拖动中的湿润度。0 = 静止。 */
    wet: () -> Float = { 0f },
): Modifier = this
    .clip(RoundedCornerShape(radius))
    .drawBehind {
        val r = CornerRadius(radius.toPx())
        val w = size.width
        val h = size.height
        val a = wet().coerceIn(0f, 1f)

        // ① 主体：半透的白。上下略亮、正中略暗 —— 玻璃的厚度方向。
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.99f),
                0.46f to Color.White.copy(alpha = 0.86f),
                1f to Color.White.copy(alpha = 0.93f),
            ),
            cornerRadius = r, size = Size(w, h),
        )
        // ①b 斜向受光：左上最亮、右下压一点暗。
        //
        // 这是"一块玻璃"和"一个白矩形"的分界线 —— 纯竖直渐变在亮底上没有
        // 方向感，看过去只是一块稍微亮一点的纸。玻璃永远有一个光源方向。
        drawRoundRect(
            brush = Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.55f),
                0.40f to Color.White.copy(alpha = 0.05f),
                1f to Color.Black.copy(alpha = 0.035f),
                start = Offset(0f, 0f),
                end = Offset(w * 0.80f, h * 0.92f),
            ),
            cornerRadius = r, size = Size(w, h),
        )
        // ② 顶面受光：上半段一道柔白，不是一条线。
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.95f),
                1f to Color.Transparent,
                endY = h * 0.36f,
            ),
            cornerRadius = r, size = Size(w, h),
        )
        // ③ 下缘内侧阴影：光穿过玻璃才到背面。
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent,
                1f to Color.Black.copy(alpha = 0.05f + 0.03f * a),
                startY = h * 0.52f, endY = h,
            ),
            cornerRadius = r, size = Size(w, h),
        )
        // ④ 移动高光 + ⑤ 折射暗带。
        //
        // 这两条必须成对出现，原因是**白纸上的白玻璃加不亮**：真机采样下来，
        // 加白最多只能把这枚胶囊从 244 推到 250（255 封顶），六个色阶在 3x 屏
        // 上等于看不见。玻璃的层次只能靠**另一侧变暗**做出来 —— 光被玻璃弯走的
        // 那一面一定比受光面暗，这就是折射。两条都是软渐变，没有边界，
        // 所以不会出现 r126 那种"横贯一条线"。
        val sx = sheen()
        if (sx > -w && sx < w * 2f) {
            val rad = h * 1.20f
            val c = Offset(sx, h * 0.28f)
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.72f + 0.28f * a),
                    0.55f to Color.White.copy(alpha = 0.14f + 0.10f * a),
                    1f to Color.Transparent,
                    center = c, radius = rad,
                ),
                radius = rad, center = c,
            )
            // 暗带在光斑的背面（间距 0.55w），拖动时跟着扫。静止时它只是让
            // 胶囊有一头稍微"厚"一点，看不出是一块脏。
            val rad3 = h * 1.35f
            val c3 = Offset(sx + w * 0.55f, h * 0.42f)
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color.Black.copy(alpha = 0.040f + 0.018f * a),
                    0.60f to Color.Black.copy(alpha = 0.014f),
                    1f to Color.Transparent,
                    center = c3, radius = rad3,
                ),
                radius = rad3, center = c3,
            )
        }
        // ⑥ 端头聚光：左右两个圆角各一小块 — 光的入射角最陡的地方。
        //    横长形才画（竖条上没有"端头"）。
        if (w > h * 1.15f) {
            val rad2 = maxOf(h * 0.78f, 1f)
            val cy = h * 0.34f
            for (cx in listOf(r.x.coerceAtMost(w * 0.5f), w - r.x.coerceAtMost(w * 0.5f))) {
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to Color.White.copy(alpha = 0.30f + 0.18f * a),
                        0.62f to Color.White.copy(alpha = 0.04f),
                        1f to Color.Transparent,
                        center = Offset(cx, cy), radius = rad2,
                    ),
                    radius = rad2, center = Offset(cx, cy),
                )
            }
        }
    }

// ================================================================ 文字

/** 次级说明文字。r114 起不再加字距：中文加字距会散架，加在英语上只是装样子。 */
@Composable
fun Label(text: String, color: Color = Dv.label3, size: Float = 11f, spacing: Float = 0f,
          modifier: Modifier = Modifier) {
    Text(text, color = color, fontSize = size.sp, letterSpacing = spacing.sp,
        fontWeight = FontWeight.Medium, modifier = modifier)
}

/** 等宽数字读数。数值永远右对齐。 */
@Composable
fun Mono(text: String, color: Color = Dv.label1, size: Float = 13f, weight: FontWeight = FontWeight.Medium,
         modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    Text(text, color = color, fontSize = size.sp, fontFamily = Dv.mono, fontWeight = weight,
        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = Dv.TABULAR),
        maxLines = maxLines, overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
        modifier = modifier)
}

/** 解释性小字。 */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier, color: Color = Dv.label3, maxLines: Int = 3) {
    Text(text, color = color, fontSize = Dv.Type.label.sp, lineHeight = 18.sp,
        maxLines = maxLines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        modifier = modifier)
}

/**
 * 分隔线（r114 降级为"辅助"，不再是结构主力）。
 *
 * 上一代用发丝线切分一切，于是界面读起来是"表格"。这一代结构靠留白和
 * 圆角卡片，线只出现在**列表行之间**，且弱到 6%。
 */
@Composable
fun Hairline(modifier: Modifier = Modifier, alpha: Float = 0.07f) {
    Box(
        modifier.fillMaxWidth().height(1.dp).drawBehind {
            drawRect(WarmUmber.copy(alpha = alpha), size = Size(size.width, 1f))
        }
    )
}

/** 竖线（列表左缘的缩进辅助）。 */
fun Modifier.vRule(alpha: Float = 0.06f, alignEnd: Boolean = true): Modifier = drawBehind {
    val x = if (alignEnd) size.width - 1f else 0f
    drawRect(WarmUmber.copy(alpha = alpha), topLeft = Offset(x, 0f), size = Size(1f, size.height))
}

/**
 * 区段标题（r114）。
 *
 * 编号从朱红换成**灰**：编号是坐标，不是状态；它天天在那儿，就不该每天喊。
 * 只有整节被折叠起来时，编号才变琥珀（"这里被收起来了"）。
 * 字距归零，字号 17sp/600，右侧箭头改成更细的 V 形。
 */
@Composable
fun SectionHeader(index: Int, title: String, open: Boolean = true,
                  trailing: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) {
    val arrow by animateFloatAsState(if (open) 0f else -90f, livelySpec(false), label = "secArrow")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(50.dp)
                .then(if (onClick != null) Modifier.iosTap(pressDim = 0.55f) { onClick() } else Modifier)
                .padding(start = Dv.Space.gutter, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("%02d".format(index),
                color = Dv.label3, fontSize = 10.sp, fontFamily = Dv.mono,
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                modifier = Modifier.width(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(title, color = Dv.label1, fontSize = 18.sp, fontFamily = Dv.nameSerif,
                fontWeight = FontWeight.Normal, letterSpacing = 0.sp)
            Spacer(Modifier.weight(1f))
            trailing?.invoke()
            if (onClick != null) {
                Spacer(Modifier.width(8.dp))
                androidx.compose.foundation.Canvas(Modifier.size(12.dp).graphicsLayer { rotationZ = arrow }) {
                    val w = size.width; val h = size.height
                    drawLine(Dv.label3, Offset(w * 0.22f, h * 0.64f), Offset(w * 0.5f, h * 0.34f),
                        strokeWidth = 1.6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(Dv.label3, Offset(w * 0.5f, h * 0.34f), Offset(w * 0.78f, h * 0.64f),
                        strokeWidth = 1.6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter)
            .height(1.dp).background(Dv.track.copy(alpha = 0.55f)))
    }
}

// ---------------------------------------------------------------- 一级导航

/**
 * 分段控件（r114，函数名沿用 [UnderlineTabs]）。
 *
 * 这是这一代最有辨识度的一个控件，也是上一代最刺眼的一处：上一代做的是
 * "三栏表 + 竖线 + 朱红规线"，把导航做成了目录；现在回到 iOS 的形状 ——
 * **一个胶囊槽 + 一枚会滑的白胶囊**。
 *
 * 为什么这样更高级：
 *  · 胶囊的圆角是槽的半高，四条边等半径，视觉上是"一体"的；表格有直角，
 *    直角在暗底上会让每一格都变成一个独立的框。
 *  · 指示器会**动**。人靠运动判断"我从哪来到哪去"，不靠读编号。
 *  · 槽本身是一层玻璃（白 6%），指示器是第二层（白 12%），两层叠出厚度。
 *
 * [numbered] 与 [dense] 保留为签名兼容：编号在胶囊里会挤成一团，dense
 * 的"页内二选一"现在也用同一个胶囊（小一号）—— 不再有第二种导航形态。
 *
 * ## r129：可以**拖**的分段控件
 *
 * 用户的诉求（原话）：「保留点击跳页，同时能按住白色胶囊拖，拖到相纸就停在
 * 相纸，拖到影调就停在影调，来回拨」。
 *
 * 这不是把点击换成拖动，是**两种输入并存**：
 *  · 点击 —— 交给每一格自己的 iosTap（按下会暗、会缩，手感不动）；
 *  · 拖动 —— 由这一层接管。只有横向位移越过 touchSlop 且横向明显占优时才
 *    认，所以竖直方向的误触不会被吃掉；一旦认了就开始 1:1 跟手，松手按
 *    **最近的一格**吸附（`roundToInt`），并回调 onSelect。
 *
 * 位置的唯一来源是 `pos`（Animatable）。拖动时改读 `dragPos`，松手先把
 * Animatable `snapTo` 到手指松开的那个位置，再交给它吸过去 —— 这样"松手"
 * 那一帧不会先跳回原格再滑出去（真机上那一帧非常刺眼）。
 *
 * 每跨过一格震一下（`Haptics.tick`），和系统分段控件的手感一致。
 */
@Composable
fun UnderlineTabs(
    labels: List<String>,
    index: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    reduceMotion: Boolean = false,
    numbered: Boolean = false,
    dense: Boolean = false,
    /**
     * [r130] 紧凑内联档：30dp 高、11.5sp 字。给「色彩 / 出片」这种
     * 挂在标签右边的一体化分段条用 —— 标准档 38dp 会把那一排撑高。
     */
    compact: Boolean = false,
    /**
     * [r130] 是否强制铺满宽度。内联时传 false，由调用方给 `weight(1f)`。
     */
    fill: Boolean = true,
    /**
     * [r131] 紧凑档每格宽度。给了就用固定宽度（不再 `weight(1f)` 铺到行尾）——
     * 校色/原色两格各 66dp，出片三格各 56dp，条子刚好包住字、不再细长得
     * 横贯半屏。标准档忽略这个值。
     */
    cellWidth: Dp = 0.dp,
    /**
     * 第 2 轮主四页签规格：高 44dp、13sp、去凹玻璃槽与胶囊滑块，
     * 改画 2×14dp 琥珀指针；[travel(280)] 与拖动跟手 / bend 回弹挂在指针上。
     */
    amberPointer: Boolean = false,
) {
    // [r131] 主分段条 46→40dp：截图里它比下面的筛选条高出一截，像一整块
    // 面板压在面板上；字 14→13sp，和「分类 / 校色」那两排更协调。
    val h = if (amberPointer) 44.dp else if (compact) 30.dp else if (dense) 36.dp else 40.dp
    val pad = if (amberPointer) 0.dp else if (compact) 2.dp else 3.dp
    val radius = if (dense) Dv.rBtn else Dv.rCard
    val n = labels.size.coerceAtLeast(1)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    // 指示器的连续坐标（0…n-1）。
    val pos = remember { Animatable(index.coerceIn(0, n - 1).toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    var dragPos by remember { mutableFloatStateOf(index.toFloat()) }
    // 拖动时的"甩"— 沿运动方向拉长、反向压扁。松手带阻尼地弹回来。
    var bend by remember { mutableFloatStateOf(0f) }

    // [r129] 手势块**只创建一次**（pointerInput 的 key 是 n，永远不变），
    // 于是它捕获的是首次组合时的 index / onSelect / reduceMotion。
    // 真机上这直接表现为"拖到别的页、胶囊滑过去了，页面却不换" ——
    // 因为松手时拿 `target != index` 去比，比的是一个永远为 0 的旧值。
    val curIndex by rememberUpdatedState(index)
    val onSelectNow by rememberUpdatedState(onSelect)
    val noMotion by rememberUpdatedState(reduceMotion)

    // [r130] 局部采样源：整条分段栏（槽 + 四格文字）先录进这一层，
    // 滑块再用它做真正的折射 —— 这样拖过去的时候，**底下的字会穿过玻璃被弯折**。
    // 上一版字画在滑块上面，玻璃只是块白渐变，字根本没进过采样，所以永远
    // 只是"白块压黑字"，用户原话："没有做出玻璃折射的那种效果"。
    // [r148.2] 分类条不再有玻璃滑块：见下面 BoxWithConstraints 的说明。

    LaunchedEffect(index) {
        if (dragging) return@LaunchedEffect
        pos.animateTo(
            index.coerceIn(0, n - 1).toFloat(),
            // [r117] 指示器跟着转场曲线走。弹簧 0.82 的过冲让白块"滑过去再
            // 弹回来"，在一排只有 4 格的控件上显得轻浮；tween 收得干净。
            // [r171.9.89] 统一走 Motion.travel（glide 曲线 + reduce 开关）。
            Motion.travel(280),
        )
    }

    val widthMod = if (cellWidth > 0.dp) Modifier.width(cellWidth * n)
        else if (fill) Modifier.fillMaxWidth() else Modifier
    BoxWithConstraints(
        modifier.then(widthMod).height(h)
            // [r122] 槽从"平涂灰块"换成凹玻璃：上缘深、下沿白、内部一层上缘阴影。
            // 这三点合起来才让"凹"读得出来 —— 平涂的灰在米白上没有方向。
            // [r148.1] 槽的凹感从 0.11 收到 0.02、底色 5% → 3.5%。
            // 之前这条横贯整块的浅灰槽 + 内阴影，在面板上像"又一块面板"，
            // 里面的白胶囊再浮一层，两层面板叠三层玻璃。现在槽几乎看不见，
            // 只负责给选中块一个落点。
            .then(if (amberPointer) Modifier else Modifier.glassWell(
                radius = radius,
                fill = WarmUmber.copy(alpha = 0.045f),
                depth = 0.02f,
            ))
            .padding(pad)
            .drawBehind {
                if (amberPointer) {
                    val y = size.height - 0.5.dp.toPx() / 2f
                    drawLine(Dv.track, Offset(0f, y), Offset(size.width, y), 0.5.dp.toPx())
                }
            }
            .pointerInput(n) {
                val segPx = size.width.toFloat() / n
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startX = down.position.x
                    val startY = down.position.y
                    // 从"眼睛看到的那个位置"起算，而不是从已提交的 index ——
                    // 上一段动画还没吸完就按下去时，胶囊不该瞬移。
                    val base = if (dragging) dragPos else pos.value
                    var active = false
                    var lastX = startX
                    var notch = base.roundToInt()
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        val dx = ch.position.x - startX
                        val dy = ch.position.y - startY
                        if (!active && kotlin.math.abs(dx) > slop &&
                            kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.1f
                        ) {
                            active = true
                            dragging = true
                            dragPos = base
                            bend = 0f
                            Haptics.tick(ctx)
                        }
                        if (active) {
                            val step = ch.position.x - lastX
                            lastX = ch.position.x
                            dragPos = (base + dx / segPx).coerceIn(0f, (n - 1).toFloat())
                            if (!noMotion) {
                                // 惯性：往哪边拖，胶囊就往哪边被"甩"长一点。
                                // 0.70 的衰减让它在两三个采样内收住，不会一直抖。
                                bend = (bend * 0.70f + (step / segPx) * 1.5f)
                                    .coerceIn(-1f, 1f)
                            }
                            val now = dragPos.roundToInt()
                            if (now != notch) {
                                notch = now
                                Haptics.tick(ctx)
                            }
                            ch.consume()
                        }
                    }
                    if (active) {
                        val target = dragPos.roundToInt().coerceIn(0, n - 1)
                        scope.launch {
                            // 先落位再交棒：snapTo 和 dragging=false 在同一个协程
                            // 帧里完成，屏幕上不会出现"跳回原格"的一帧。
                            pos.snapTo(dragPos)
                            dragging = false
                            if (target != curIndex) {
                                onSelectNow(target)   // 剩下的吸附交给 LaunchedEffect(index)
                            } else {
                                pos.animateTo(target.toFloat(),
                                    if (noMotion) snap() else FpJelly.settle)
                            }
                        }
                        // [r171.9.89] 松手回弹：原 0.42 低阻尼会连晃两下，和现在
                        // 的铭牌语言不搭；收到 0.65 中等阻尼，只回一次就稳住。
                        scope.launch {
                            androidx.compose.animation.core.animate(
                                bend, 0f,
                                animationSpec = if (noMotion) snap()
                                else spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow),
                            ) { v, _ -> bend = v }
                        }
                    }
                }
            }
    ) {
        val segW = maxWidth / n
        val dens = LocalDensity.current
        val segPx = with(dens) { segW.toPx() }
        // 哪一格是"当前"：暂停在拖动位置最近的格上。derivedStateOf 让它
        // 只在**跨格**那一帧重组，拖动时不会每帧重排四行字。
        val near by remember(n) {
            derivedStateOf {
                (if (dragging) dragPos else pos.value).roundToInt().coerceIn(0, n - 1)
            }
        }
        // 铭牌底块（r171.9.45）：暖抬起底，先画在文字之下。
        //
        // 关键三件事（缺一就不是玻璃）：
        //  1. source = segSource —— 采样源是刚录进去的那排字，不是空的舞台纸；
        //  2. sampleAt 给视觉位置 —— translationX 不改布局坐标，必须显式告诉
        //     玻璃"你现在在第几格"，否则滑到第三格采到的还是第一格的字；
        //  3. tint 降到 0.10、blur 1.5dp —— 字要能透上来。tint 0.24 那一档
        //     会把字冲成雾里的影子，就是用户说的"磨砂"。
        val glassRadius = radius - pad
        val pNow = { if (dragging) dragPos else pos.value }
        if (!amberPointer) Box(
            Modifier.width(segW).fillMaxHeight()
                .graphicsLayer {
                    val p = pNow()
                    translationX = p * segPx
                    val b = bend.coerceIn(-1f, 1f)
                    // 拉长的原点在被"拖走"的那一头：只有前缘延伸，后缘跟手。
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(
                        if (b >= 0f) 0f else 1f, 0.5f)
                    scaleX = 1f + b * 0.045f
                    scaleY = 1f - kotlin.math.abs(b) * 0.03f
                }
                // 影子只在槽里那一点空间，给大了会被圆角裁成一条直线。
                // [r135] 从 Modifier.shadow 换成 ringShadow：这一枚是半透明
                // 玻璃，平台阴影会从它内部透出一圈暗框（"滑块里有个小方块"）。
                // [r148.1] 指示块从"凸透镜玻璃珠"改成**一层淡琥珀**。
                //
                // 原来这枚是整屏最亮的东西：白 tint + 上缘高光 + 描边 + 一
                // 圈 ringShadow，在深色面板上像一颗弹珠滚在页签里，和周围
                // 的发丝线、平涂刻度完全不是一套语言。用户说的"胶囊玻璃突兀"
                // 就是它。
                // 现在只留一层 14% 的琥珀 + 选中字同色：位置靠"颜色块在动"
                // 交代（没有折射、没有影子、没有边），和滑杆的琥珀游标一致。
                // r171.9.47：启用玻璃折射到滑块底块。它和 segSource 是兄弟节点
                // （同在 BoxWithConstraints 下），不构成"source 子树引用自己玻璃"的递归。
                // 参数克制：小折射 + 低 tint + 关高光，维持仪器铭牌语言，不做弹珠。
                // [r171.9.94] 去掉液态玻璃折射与高光：哑光铭牌 + 一道旧铜发丝边，
                // 选中身份交给「字更亮 + 一道边」，不再靠一块发亮的玻璃弹珠。
                // [第 6 轮 P1-6] 橙色纪律：非主四页签的选中块不再用橙色描边，
                // 改 track 描边 + panelTop 底 + label 文字。
                .instrumentSurface(glassRadius, Dv.panelTop,
                    rim = Dv.track)
        )
        // 文字画在铭牌底块之上（r171.9.45）：底块不透明，若后画会盖住选中格的字，
        // 表现为"拖到哪一格哪一格没字"。先底后字，字永远可见。
        // 果冻透镜：选中格文字做各向异性放大 + 边缘色散（吃自己内容，不引用 source，安全）。
        // 拖动时透镜全开（0.26），静止时收到极淡（0.05），维持"仪器铭牌"的克制。
        // 果冻透镜：选中格文字做各向异性放大 + 边缘色散（吃自己内容，不引用 source，安全）。
        // 拖动时透镜全开（0.26），静止时收到极淡（0.05），维持"仪器铭牌"的克制。
        // [r171.9.89] 拖动起止不再瞬切透镜强度：各向异性放大与色散走 settle
        // 弹簧缓入缓出，起手和落手都不再"跳一下"。
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            labels.forEachIndexed { i, label ->
                val sel = i == near
                val ink by androidx.compose.animation.animateColorAsState(
                    if (sel) Dv.label1 else (if (amberPointer) Dv.label3 else Dv.label2),
                    if (reduceMotion) snap() else spring(dampingRatio = 1f, stiffness = Spring.StiffnessMedium),
                    label = "segInk$i")
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .iosTap(pressDim = 0.55f, haptic = true) { onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label, color = ink,
                        // [r133] 选中格的字会被凸透镜玻璃放大 —— 真机量到主条放大约
                        // 20%、小条（色彩/分类，槽只有 30dp 高）放大约 27%，于是
                        // 「胶片」「原色」「全部」比同排其它字大一圈，三条摆在一起
                        // 就不协调。两处修正：① 把 refractionHeight 从 10/8dp 降到
                        // 6/5dp（放大回落到 ~11–14%，凸透镜的弯折/高光/彩边全留着，
                        // 玻璃效果一点没减）；② 选中格源字减 1sp 抵消剩余放大，视觉
                        // 上四个字一样大。玻璃层、采样、高光参数一概未动。
                        // [r148.1] 指示块不再是凸透镜，选中格的字不会被放大，
                        // 所以不再做 -1sp 的抵消 —— 四个字必须一样大。
                        fontSize = (if (amberPointer) 15f else if (compact) 11.5f else if (dense) 12.5f else 13f).sp,
                        fontFamily = if (amberPointer) Dv.serif else null,
                        fontWeight = if (amberPointer) FontWeight.Normal
                                     else if (sel) FontWeight.SemiBold else FontWeight.Medium,
                        letterSpacing = if (amberPointer) 0.3.sp else 0.sp,
                        maxLines = 1,
                    )
                }
            }
        }
        // [v2.5 规格 §4.4] 橙色小三角指针：底 9dp × 高 7dp，尖朝上，位于分隔线上，
        // 300ms 弹簧 / DvTheme.blend 跟随；pos / dragPos / bend 在 graphicsLayer 里 deferred 读。
        if (amberPointer) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(7.dp)
                    .graphicsLayer {
                        val p = pNow()
                        translationX = (p + 0.5f) * segPx - size.width / 2f
                        val b = bend.coerceIn(-1f, 1f)
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(
                            if (b >= 0f) 0f else 1f, 0.5f)
                        scaleX = 1f + b * 0.45f
                    }
                    .drawBehind {
                        val half = 4.5.dp.toPx()
                        val h = 7.dp.toPx()
                        val cx = size.width / 2f
                        drawPath(
                            Path().apply {
                                moveTo(cx, 0f)
                                lineTo(cx + half, h)
                                lineTo(cx - half, h)
                                close()
                            },
                            Dv.pointer,
                        )
                    }
            )
        }
    }
}

/**
 * 一体化选择条（r130）：一排筛选项收进**一条**玻璃槽，选中项是一枚会滑动的玻璃块。
 *
 * 分类原来是一排独立胶囊 —— 用户说"一体性更强"（原话："分类好像也可以这么做"），
 * 和上面的分段控件变成同一种形态。
 *
 * ## r137：按住玻璃块拖动
 *
 * 用户原话："分类那里要可以按住那个白色玻璃块滑动…它有没显示完全的地方，我按住
 * 那个滑块往那边拖，底下的分类会往后走。"
 *
 * r130 的注释当时写着"这里不做拖动吸附（滚动容器会把手势吃掉）"——那句话说得
 * 不全对：手势不是消失了，而是**被外层的水平滚动接走**，于是按住滑块只能滚条子、
 * 松手什么也不发生，滑块始终停在原来那一格下面，看起来像"按不动"。
 *
 * 现在滑块自己接管这段手势，规则是「拖动 = 滚条子」：
 *
 *  - 手指移动多少，条子就滚多少（`dispatchRawDelta`），滑块**跟着条子走**，
 *    所以视觉上它一直贴在指头下面，而底下的分类从它底下往后过。这正是用户
 *    描述的那个画面 —— 他没有要求滑块脱离指头单独飞。
 *  - 拖动**过程中不换分类**。每跨一格就 onSelect 的话，网格要按新分组重建，
 *    还会触发一次重新冲洗，拖过五格就是五次重绘 + 五次冲洗，手指下面会卡。
 *  - 松手时按滚过的距离四舍五入成格数，**一次**提交；不足半格就滚回原位。
 *    这半格就是吸附阈值，和 [DvSegBar] 的手感一致。
 *
 * 注意这里算的是「滚了多少」而不是「指头到了哪」：滚动会被槽的两端钳住，
 * 到了头指头还在走、条子不走了，用指头位移算会凭空跳过好几格。
 */
@Composable
fun DvPickerBar(
    labels: List<String>,
    index: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    reduceMotion: Boolean = false,
) {
    val n = labels.size.coerceAtLeast(1)
    val h = 30.dp
    val pad = 2.dp
    val radius = Dv.rChip
    val ctx = LocalContext.current
    val dens = LocalDensity.current
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    // 手势块只建一次（key 稳定），捕获的是首帧的 index / onSelect ——
    // DvSegBar 踩过这个坑（r129）：拖着胶囊滑过去，页面却不换，因为松手时
    // 比的 `target != index` 永远对着 0。这里同样要走 rememberUpdatedState。
    val curIndex by rememberUpdatedState(index)
    val onSelectNow by rememberUpdatedState(onSelect)
    val pos by animateFloatAsState(
        index.coerceIn(0, n - 1).toFloat(),
        if (reduceMotion) snap() else tween(Motion.QUICK, easing = Motion.glide),
        label = "pickerPos",
    )
    val segSource = rememberLiquidSource(active = true)

    val segW = 68.dp
    val segPx = with(dens) { segW.toPx() }
    // 选中项滚进可视区，滑到边缘时也能看见玻璃块。
    LaunchedEffect(index) {
        runCatching { scroll.animateScrollTo((segPx * index).toInt() - 120) }
    }

    // [r148.2] 厂商 / 系列这条**滑动胶囊**改成一根刻字条。
    //
    // 原来是"凹槽 + 一颗液态玻璃滑块"：槽是 5% 黑（在近黑面板上根本不存在），
    // 滑块却有高光、有折射、有边缘受光 —— 整屏最亮的四块玻璃全在这里，
    // 用户说"厂商系列的滑动胶囊很突兀"就是这个。
    // 现在和页签、号数用同一套：没有底、没有玻璃，选中项由**一根琥珀短横**
    // 交代，字在它上面一档白。滑块的位移动画保留（拖动仍然是连续的）。
    BoxWithConstraints(
        modifier.height(h)
            .padding(horizontal = pad)
            .horizontalScroll(scroll)
    ) {
        Row(Modifier.width(segW * n).fillMaxHeight()) {
            labels.forEachIndexed { i, label ->
                val sel = i == index
                val ink by androidx.compose.animation.animateColorAsState(
                    if (sel) Dv.label1 else Dv.label2, fluidSpec(false), label = "pickInk$i")
                Box(
                    Modifier.width(segW).fillMaxHeight()
                        .iosTap(pressDim = 0.55f, haptic = true) { onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, color = ink, fontSize = 10.5f.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                        letterSpacing = 0.sp, maxLines = 1)
                }
            }
        }
        // 指示条：一条贴在槽底的琥珀短横。没有底、没有边、没有影子。
        val pNow = { pos }
        Box(
            Modifier.width(segW).fillMaxHeight()
                .graphicsLayer { translationX = pNow() * segPx }
                // [r137] 拖动接管：挂在这里而不是槽上，手势的"起点判定"就天然
                // 限定在滑块那一格 —— 按在别的分类上仍然是横向滚动（滚动容器
                // 自己处理），按在滑块上才是"拖滑块"。
                .pointerInput(n, segPx) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val base = scroll.value
                        var lastX = down.position.x
                        var active = false
                        // [r137.1] 滚到头之后指头还在走，这一段位移没有任何地方
                        // 吸收，如果只按"滚了多少"算格数，拖到最右边就再也拖不动
                        // 下一格 —— 而最右边那几项恰恰是平时滚不到、只能靠拖的。
                        // 这里把没被滚动吸收的位移记下来，补进格数。
                        var leftover = 0f
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            val dx = ch.position.x - down.position.x
                            val dy = ch.position.y - down.position.y
                            // 和 DvSegBar 同一个门槛：横向够长、且明显比纵向长，
                            // 才认成拖动。否则竖着划面板时会被这里抢走。
                            if (!active && kotlin.math.abs(dx) > slop &&
                                kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.1f
                            ) {
                                active = true
                                Haptics.tick(ctx)
                            }
                            if (active) {
                                val step = ch.position.x - lastX
                                lastX = ch.position.x
                                val want = -step
                                val used = scroll.dispatchRawDelta(want)
                                leftover += want - used
                                ch.consume()
                            }
                        }
                        if (active) {
                            val moved = ((scroll.value - base + leftover) / segPx).roundToInt()
                            val target = (curIndex + moved).coerceIn(0, n - 1)
                            if (target != curIndex) {
                                onSelectNow(target)
                            } else {
                                // 不足半格：滚回去。滑块不能停在两个字中间。
                                scope.launch { scroll.animateScrollTo(base) }
                            }
                        }
                    }
                }
                .drawBehind {
                    val selW = 18.dp.toPx()
                    val y = size.height - 1.5.dp.toPx()
                    drawLine(
                        color = Dv.accent,
                        start = Offset((size.width - selW) / 2f, y),
                        end = Offset((size.width + selW) / 2f, y),
                        strokeWidth = 2.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    )
                }
        )
    }
}

// ---------------------------------------------------------------- 二级选项

/**
 * 选项胶囊（r114 / r129 缩小一档）。
 *
 * 未选 = 一层薄玻璃；选中 = 一层厚玻璃 + 离纸更远。**不用琥珀**：胶囊是
 * "可以选的东西"，琥珀留给"已经在发生的事"。
 *
 * ## r129 的两处修正
 *
 * 1. **尺寸**。上一版内边距 14×9、字号 12sp，实机高 33dp —— 一条「分类」里
 *    塞六七枚，整行像一排按钮砖。现在 12×6.5（[dense] 再收一档到 8×4.5），
 *    行高降到 24dp 左右：它们是**筛选项**，不是主操作。
 *    [r130] 分类那排已经整体换成 [DvPickerBar]；[dense] 现在只给「号数」用。
 * 2. **投影**。5~7dp 的纯黑投影在米白纸上没有过渡：一圈边界清楚的黑边，
 *    用户的原话是"像一刀切"。更麻烦的是它被水平滚动容器**裁掉**了 ——
 *    滚动行的高度就等于胶囊高，影子上下各有一截落在裁剪区外，于是影子
 *    上下各出现一条横线。现在投影降到 2.5dp、颜色带 alpha，裁剪行也留了
 *    上下 3dp 的余量（见 Panels.kt 的分类行）。
 *
 * [dense] 只给"会横向滚动的一长排筛选项"用（号数）。
 */
/**
 * [DvChip 暗舱键列 B] 普通 chips / 纯动作 chip。
 * 未选中只有文字（无底板无描边）；选中 = Plate 28dp + Glow 44dp（外扩 8dp）；
 * 纯动作 chip（action=true）常驻 Plate + Glow（glow alpha 夜 0.45 / 日 0.30）。
 */
@Composable
fun DvChip(
    label: String, selected: Boolean, onClick: () -> Unit,
    modifier: Modifier = Modifier, size: Int = 12, dense: Boolean = false,
    ink: Color = Dv.label1,
    crisp: Boolean = false,
    action: Boolean = false,
) {
    val night = DvTheme.night.value
    val reduce = Motion.reduce
    val shown = selected || action
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val tw = measurer.measure(
        androidx.compose.ui.text.AnnotatedString(label),
        androidx.compose.ui.text.TextStyle(fontSize = 13.sp,
            fontWeight = if (shown) FontWeight.Medium else FontWeight.Normal),
    ).size.width
    val d = LocalDensity.current
    val chipW = with(d) { (tw + 24.dp.toPx()).toDp() }.coerceAtLeast(48.dp)
    val plateL = rememberProgressBitmap(chipRes("plate_l", night))
    val plateM = rememberProgressBitmap(chipRes("plate_m", night))
    val plateR = rememberProgressBitmap(chipRes("plate_r", night))
    val glowL = rememberProgressBitmap(chipRes("glow_l", night))
    val glowM = rememberProgressBitmap(chipRes("glow_m", night))
    val glowR = rememberProgressBitmap(chipRes("glow_r", night))
    val fade by animateFloatAsState(
        if (shown) 1f else 0f,
        if (reduce) snap() else tween(140, easing = Motion.out),
        label = "chipFade",
    )
    var pressed by remember { mutableStateOf(false) }
    val press by animateFloatAsState(
        if (pressed) 0.97f else 1f,
        if (pressed) tween(90) else spring(dampingRatio = 0.78f, stiffness = 320f),
        label = "chipPress",
    )
    Box(
        modifier.padding(end = if (dense) 6.dp else 8.dp)
            .size(chipW, 40.dp)
            .graphicsLayer { scaleY = if (reduce) 1f else press }
            .semantics { contentDescription = label }
            .iosTap(pressScale = 1f, pressDim = 1f, haptic = true,
                onPressedChange = { pressed = it }, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (fade > 0.01f) {
            Box(Modifier.offset(x = (-8).dp, y = (-2).dp).size(chipW + 16.dp, 44.dp)) {
                ThreeSlice(glowL, glowM, glowR, 22.dp, Modifier.matchParentSize(),
                    alpha = fade * (if (action) (if (night) 0.45f else 0.30f) else 1f))
            }
            Box(Modifier.size(chipW, 28.dp)) {
                ThreeSlice(plateL, plateM, plateR, 18.dp, Modifier.matchParentSize(), alpha = fade)
            }
        }
        Text(label, color = chipInk(night, shown), fontSize = 13.sp,
            fontWeight = if (shown) FontWeight.Medium else FontWeight.Normal, maxLines = 1)
    }
}

// ---------------------------------------------------------------- 开关

/**
 * [DvToggle v4] 滑条同源滚花滚轮 + 内凹槽 + 暖白灯带。
 *
 * 视觉占位 50×28dp 不变，7 层素材严格按 外晕 → 轨道 → 内唇 → 灯带 → 投影 → 滚轮光晕 → 滚轮 叠放；
 * 行程 13→37dp（24dp），可中断弹簧 ζ=0.78 / stiffness=320，切换带 0.55s 余烬脉冲（+30% 辉光），
 * 减少动态直接 snapshot 到终态。不再画旧橙色状态点。
 */
@Composable
fun DvToggle(checked: Boolean, onChange: (Boolean) -> Unit, desc: String? = null,
             enabled: Boolean = true) {
    val night = DvTheme.night.value
    val reduce = Motion.reduce
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(if (checked) 1f else 0f) }
    val flare = remember { Animatable(0f) }
    val press = remember { Animatable(1f) }
    var pressed by remember { mutableStateOf(false) }

    LaunchedEffect(checked) {
        if (reduce) {
            progress.snapTo(if (checked) 1f else 0f)
            flare.snapTo(0f)
            press.snapTo(1f)
        } else {
            launch {
                progress.animateTo(
                    if (checked) 1f else 0f,
                    spring(dampingRatio = 0.78f, stiffness = 320f, visibilityThreshold = 0.001f),
                    initialVelocity = progress.velocity,
                )
            }
            launch {
                flare.snapTo(0f)
                flare.animateTo(1f, tween(140, easing = LinearEasing))
                flare.animateTo(0f, tween(410, easing = FastOutSlowInEasing))
            }
        }
    }
    LaunchedEffect(pressed) {
        if (reduce) {
            press.snapTo(1f)
        } else if (pressed) {
            press.animateTo(1.045f, tween(90, easing = Motion.out))
        } else {
            press.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 320f))
        }
    }

    val p = progress.value.coerceIn(-0.02f, 1.05f)
    val p01 = p.coerceIn(0f, 1f)
    val glow = (0.82f * p01 + 0.30f * flare.value).coerceIn(0f, 1f)
    val thumbCx = 13.dp + 24.dp * p
    val trackRes = if (night) R.drawable.skin_toggle_track_night else R.drawable.skin_toggle_track_day
    val lipRes = if (night) R.drawable.skin_toggle_lip_night else R.drawable.skin_toggle_lip_day
    val fillRes = if (night) R.drawable.skin_toggle_fill_night else R.drawable.skin_toggle_fill_day
    val shadowRes = if (night) R.drawable.skin_toggle_thumb_shadow_night else R.drawable.skin_toggle_thumb_shadow_day
    val glowThumbRes = if (night) R.drawable.skin_toggle_glow_thumb_night else R.drawable.skin_toggle_glow_thumb_day
    val glowTrackRes = if (night) R.drawable.skin_toggle_glow_track_night else R.drawable.skin_toggle_glow_track_day
    val thumbRes = if (night) R.drawable.skin_toggle_thumb_night else R.drawable.skin_toggle_thumb_day
    val tTrack = if (night) 0.90f else 0.66f
    val tLip = if (night) 0.92f else 0.76f
    val tThumb = if (night) 0.92f else 0.66f

    Box(
        Modifier.size(50.dp, 28.dp)
            .semantics {
                if (desc != null) contentDescription = desc
                stateDescription = if (checked) "已开启" else "已关闭"
            }
            .iosTap(enabled = enabled, pressScale = 1f, pressDim = 1f, haptic = true,
                onPressedChange = { pressed = it }) { onChange(!checked) }
    ) {
        // 1 轨道外晕：80×48dp，用 matchParentSize + Center 严格居中于 50×28 轨道中心，不占布局
        if (glow > 0.01f) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
                Image(painterResource(glowTrackRes), contentDescription = null,
                    modifier = Modifier.requiredSize(80.dp, 48.dp),
                    contentScale = ContentScale.FillBounds, alpha = glow * tTrack)
            }
        }
        // 2 轨道：50×28dp（凹槽与灯槽已烘焙）
        Image(painterResource(trackRes), contentDescription = null,
            modifier = Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
        // 3 内唇受光
        if (p01 > 0.01f) {
            Image(painterResource(lipRes), contentDescription = null,
                modifier = Modifier.matchParentSize(), contentScale = ContentScale.FillBounds,
                alpha = p01 * tLip)
        }
        // 4 灯带：左端 x=7dp，右端 1:1 接 thumbCx，高 8dp 居中 y=10dp
        if (p01 > 0.01f) {
            val fillW = (thumbCx - 7.dp).coerceAtLeast(0.dp)
            if (fillW > 0.dp) {
                Image(painterResource(fillRes), contentDescription = null,
                    modifier = Modifier.offset(x = 7.dp, y = 10.dp).size(fillW, 8.dp),
                    contentScale = ContentScale.FillBounds, alpha = (p01 * 1.12f).coerceIn(0f, 1f))
            }
        }
        // 5 滚轮投影：12×18dp，中心 (thumbCx, 16dp)
        Image(painterResource(shadowRes), contentDescription = null,
            modifier = Modifier.offset(x = thumbCx - 6.dp, y = 7.dp).size(12.dp, 18.dp),
            alpha = 0.95f)
        // 6 滚轮光晕：32×32dp，中心 (thumbCx, 14dp)
        if (glow > 0.01f) {
            Image(painterResource(glowThumbRes), contentDescription = null,
                modifier = Modifier.offset(x = thumbCx - 16.dp, y = -2.dp).size(32.dp, 32.dp),
                contentScale = ContentScale.FillBounds, alpha = glow * tThumb)
        }
        // 7 滑条同源滚花滚轮：12×18dp，中心 (thumbCx, 14dp)，按下 1.045× / 1.03×
        Image(painterResource(thumbRes), contentDescription = null,
            modifier = Modifier.offset(x = thumbCx - 6.dp, y = 5.dp).size(12.dp, 18.dp)
                .graphicsLayer {
                    scaleX = press.value
                    scaleY = 1f + (press.value - 1f) * (0.03f / 0.045f)
                })
    }
}

// ---------------------------------------------------------------- 图标按钮

/** 圆角矩形图标按钮：与顶栏同一几何家族，不出现孤立圆形。 */
@Composable
fun DvIconButton(
    glyph: Glyph, desc: String, onClick: () -> Unit,
    tint: Color = Dv.label1, box: Dp = 44.dp, glyphSize: Dp = 21.dp,
    bg: Color = Color.Transparent,
) {
    Box(Modifier.size(box)
        .then(if (bg != Color.Transparent) Modifier.machinedKey(10.dp, base = bg, ring = true)
              else Modifier.clip(RoundedCornerShape(10.dp)))
        .semantics { contentDescription = desc }
        .iosTap(enabled = true, pressScale = 0.90f, pressDim = 0.5f, haptic = true, onClick = onClick),
        contentAlignment = Alignment.Center) {
        GlyphIcon(glyph, tint, glyphSize)
    }
}

/** 撤销 / 重做：[v2.9 §2.4] 无底平面图标按钮，24dp 源图显示 22dp，热区 48dp；禁用 40% α。 */
@Composable
fun DvHistButton(
    desc: String, enabled: Boolean, mirror: Boolean = false, onClick: () -> Unit,
) {
    val res = if (DvTheme.night.value) R.drawable.ic_sub_undo_night else R.drawable.ic_sub_undo_day
    Box(
        Modifier.size(48.dp).semantics { contentDescription = desc }
            .iosTap(enabled = enabled, pressScale = 0.90f, pressDim = 0.55f, haptic = true, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(res), contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(22.dp).graphicsLayer {
                scaleX = if (mirror) -1f else 1f
                alpha = if (enabled) 1f else 0.4f
            },
        )
    }
}

// ---------------------------------------------------------------- 折叠分组

/**
 * 可折叠分组。展开动画换成"高度弹簧 + 淡入"，和 [UnderlineTabs] 的弹簧同族。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Section(
    title: String, en: String, index: Int, open: Boolean, onToggle: (Int) -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    /** [第 9 轮 P0-5] 显示序号；折叠状态仍按内部 [index] 存取，不泄漏内部 id。 */
    displayIndex: Int = index,
    content: @Composable ColumnScope.() -> Unit,
) {
    val biv = remember { BringIntoViewRequester() }
    // [第8轮] 仅在「用户从收起点开」时自动滚入视口；页面初次组合时默认展开的分组
    // 不再抢滚动位置（否则进「全部参数」会直接跳到最后一个展开组）。
    var wasOpen by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        val justOpened = open && !wasOpen
        wasOpen = open
        if (justOpened) {
            kotlinx.coroutines.delay(140)
            biv.bringIntoView()
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.bringIntoViewRequester(biv)) {
            SectionHeader(displayIndex, title, open, trailing) { onToggle(index) }
        }
        // [r171.9.89] 展开/收起统一走 Motion 档位（进入 FLOW、退场 QUICK），
        // 退场比进场快，不再散落字面量时长。
        AnimatedVisibility(
            open,
            enter = expandVertically(
                animationSpec = Motion.settle(),
                expandFrom = Alignment.Top,
            ) + fadeIn(Motion.enter(Motion.FLOW)),
            exit = shrinkVertically(
                animationSpec = Motion.settle(),
                shrinkTowards = Alignment.Top,
            ) + fadeOut(Motion.exit(Motion.QUICK)),
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) { content() }
        }
    }
}

/**
 * 参数读数行：名字（左）· 读数（右）。滑杆在 [ParamBlock] 里紧跟其下。
 */
@Composable
fun ParamRow(title: String, value: String, modifier: Modifier = Modifier, note: String? = null) {
    Row(modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Dv.label1, fontSize = 14.sp, letterSpacing = 0.sp)
        if (note != null) {
            Spacer(Modifier.width(8.dp))
            Text(note, color = Dv.label3, fontSize = 11.sp,
                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
        } else {
            Spacer(Modifier.weight(1f))
        }
        Spacer(Modifier.width(8.dp))
        DotReadout(value)
    }
}

/** 参数块：一行读数 + 紧贴的一条滑杆。 [v2.9 §1] 平底、1dp track 分隔。 */
@Composable
fun ParamBlock(title: String, value: String, note: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        ParamRow(title, value, note = note)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter)) { content() }
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter)
                .height(1.dp).background(Dv.track.copy(alpha = 0.35f))
        )
    }
}

/** [v2.9 §1] 统一索引标题：NN（10sp Mono label3）+ 衬线中文 18sp + 右摘要 11sp + 1dp track。 */
@Composable
fun DvIndexHead(index: String, title: String, summary: String? = null) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter).height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(index, color = Dv.label3, fontSize = 10.sp, fontFamily = Dv.mono,
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                modifier = Modifier.width(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(title, color = Dv.label1, fontSize = 18.sp, fontFamily = Dv.nameSerif,
                fontWeight = FontWeight.Normal, modifier = Modifier.weight(1f))
            if (summary != null) Mono(summary, color = Dv.label2, size = 11f)
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter)
            .height(1.dp).background(Dv.track.copy(alpha = 0.55f)))
    }
}

/** [v2.9 §2.7] 二级页平面 header：← 返回 40dp 热区 + 衬线标题 20sp + 右侧 11sp Mono 说明 + 1dp 底线。 */
@Composable
fun DvSubHeader(title: String, note: String? = null, onBack: () -> Unit,
                action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(48.dp).padding(horizontal = Dv.Space.gutter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val backRes = if (DvTheme.night.value) R.drawable.ic_sub_back_night else R.drawable.ic_sub_back_day
            Box(
                Modifier.size(40.dp).semantics { contentDescription = "返回" }
                    .iosTap(pressDim = 0.7f, haptic = true, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Image(painterResource(backRes), contentDescription = null,
                    contentScale = ContentScale.Fit, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text(title, color = Dv.label1, fontSize = 20.sp,
                fontFamily = Dv.nameSerif, fontWeight = FontWeight.Normal,
                modifier = Modifier.weight(1f))
            if (note != null) Mono(note, color = Dv.label2, size = 11f)
            if (action != null) {
                Spacer(Modifier.width(8.dp))
                action()
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Dv.track.copy(alpha = 0.55f)))
    }
}

/** 分组之间的留白（保留旧名）。 */
@Composable
fun VSpace(h: Int) = Spacer(Modifier.height(h.dp))

/**
 * 面板顶边（r114）。
 *
 * 上一代是"1px 硬亮线 + 12dp 内阴影"，为的是把字从照片上切开。
 * 这一代面板自己是一块浮起来的玻璃（有圆角、有描边、有缝），顶边不需要
 * 再画任何东西 —— 只保留一道极淡的顶部雾，让玻璃看起来是受光的。
 */
fun Modifier.sheetInset(alpha: Float = 0.0f, depth: Dp = 12.dp): Modifier =
    this.drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.55f),
                1f to Color.Transparent,
                endY = depth.toPx(),
            ),
            size = Size(size.width, depth.toPx()),
        )
    }

/**
 * 系统「自动旋转」开关的实时状态（r148.5）。
 *
 * 观片台能横能竖，靠的是把 Activity 的方向交回重力（FULL_SENSOR）。但那个旗子
 * **会绕过用户自己设的方向锁定** —— 用户在下拉栏里锁了竖屏，一进观片台照样横过去，
 * 退出又转回来，手感就是"我的锁定被这个 App 无视了"。
 *
 * 这里读 `Settings.System.ACCELEROMETER_ROTATION`（1 = 允许旋转，0 = 已锁定），
 * 并用 ContentObserver 跟着走 —— 用户在观片台里下拉关掉/打开旋转，界面要立刻知道，
 * 不需要退出重进。读系统设置不需要任何权限。
 */
@Composable
fun rememberAutoRotateEnabled(): Boolean {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(readAutoRotate(ctx)) }
    DisposableEffect(ctx) {
        val obs = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { on = readAutoRotate(ctx) }
        }
        runCatching {
            ctx.contentResolver.registerContentObserver(
                android.provider.Settings.System.getUriFor(
                    android.provider.Settings.System.ACCELEROMETER_ROTATION),
                false, obs,
            )
        }
        onDispose { runCatching { ctx.contentResolver.unregisterContentObserver(obs) } }
    }
    return on
}

/** 读一次系统自动旋转开关；读不到时按"允许旋转"处理（大多数机器的默认）。 */
fun readAutoRotate(ctx: Context): Boolean = runCatching {
    android.provider.Settings.System.getInt(
        ctx.contentResolver,
        android.provider.Settings.System.ACCELEROMETER_ROTATION, 1,
    ) == 1
}.getOrDefault(true)
