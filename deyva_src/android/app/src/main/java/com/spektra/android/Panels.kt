package com.spektra.android

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * [r98] 柔光镜（diffusion filter）的界面状态。
 *
 * 四支镜子是真实存在的光学器材，而不是滤镜参数：Black Pro-Mist 与 Pro-Mist 是
 * Tiffen 的柔光镜（黑点是靠"黑"吸收高光、把光晕压回去，所以高光边缘不糊而发亮），
 * Glimmerglass 是最轻的一支（高光周围一圈短光晕，暗部几乎不动），CineBloom 是
 * 大颗粒的漫射。
 *
 * [r99] 之前这里把 Glimmerglass 写成了「星芒」，是错的：它只是柔光镜，**没有
 * 芒线**。真正的星芒（十字衍射）是另一支独立的东西，见 `StarFilterCfg` 与引擎的
 * `node_star_filter` —— 上游没有这一支，是本仓库自己加的 native-only 效果。
 *
 * 引擎里每支是一张自己的 PSF（`core/diffusion_psf.cpp`，照抄上游 diffusion.py），
 * 所以换镜子换的是核，不是把同一张核调参数 —— 这也是它们看起来不一样的原因。
 */
data class DiffusionCfg(
    val active: Boolean = false,
    val family: String = "black_pro_mist",
    // [r103] 默认从 0.5 提到 1.0。0.5 时黑柔的等效模糊只有约 1.3 px（1080 长边
    // 预览）—— 那不是"柔"，那是"看不出来"。1.0 是这支镜子在实拍里最常用的档。
    val strength: Float = 1f,     // 0–2，引擎的 p_s 从这里映射
    val warmth: Float = 0f,       // −1.5–1.5，光晕的偏暖/偏冷
    val scale: Float = 1f,        // 0.25–4，光晕铺开的尺度

    // [r102] 一支镜子的三层结构（核 / 晕 / 泛光）。1.0 = 原厂。
    //
    // 这六项和上面的 strength 是**正交**的两件事：strength 决定"有多少光被
    // 散射出去"（引擎的 p_s），这六项决定"散成什么形状"（PSF 里三层各自的
    // 权重和 λ）。所以强度不动只改结构，是换了一支形状不同的镜子，而不是
    // 把同一支调浓。
    //
    // intensity 是**配比**不是亮度：引擎 `resolve_family()` 里三层各自乘上
    // 强度后重新归一化（w_i / Σw），三个一起乘 2 结果完全不变。界面上因此
    // 显示的是归一化后的百分比（`diffusionSplit`），不是原始数值。
    // size 是这一层 λ 的倍率，1.0 = 原厂（读数会换算回 µm）。
    val coreIntensity: Float = 1f, val coreSize: Float = 1f,
    val haloIntensity: Float = 1f, val haloSize: Float = 1f,
    val bloomIntensity: Float = 1f, val bloomSize: Float = 1f,
) {
    /** 六项是否都还在原厂位置。界面据此显示「原厂 / 已调整」与复位钮。 */
    val atStock: Boolean
        get() = kotlin.math.abs(coreIntensity - 1f) < 5e-4f && kotlin.math.abs(coreSize - 1f) < 5e-4f &&
                kotlin.math.abs(haloIntensity - 1f) < 5e-4f && kotlin.math.abs(haloSize - 1f) < 5e-4f &&
                kotlin.math.abs(bloomIntensity - 1f) < 5e-4f && kotlin.math.abs(bloomSize - 1f) < 5e-4f
}

/**
 * [r102] 一支镜子的三层原厂形状：λ 单位 µm，权重是无量纲的核/晕/泛光占比
 * （三者相加为 1）。**逐行镜像引擎** `core/diffusion_psf.cpp` 的 `kFamilies[]`
 * —— 那边改了这里就要跟着改。
 *
 * 这里只用来显示（λ 读数、配比条），不参与渲染：即使哪天两边不同步，错的
 * 是界面上那个数字，画面仍然是引擎给的。这也是为什么它敢硬编码在 Kotlin 里。
 *
 * 四支的差别一眼能看出来：微光是 10/50/260 µm、核占六成（最"紧"，只有很短的
 * 柔边）；漫射是 20/200/1000 µm、泛光占近半（最"雾"）；黑白两支在中间。
 */
private data class DiffusionShape(
    val coreUm: Double, val haloUm: Double, val bloomUm: Double,
    val coreW: Double, val haloW: Double, val bloomW: Double,
)

private val DIFFUSION_SHAPES: Map<String, DiffusionShape> = mapOf(
    "glimmerglass"   to DiffusionShape(10.0,  50.0,  260.0, 0.60, 0.30, 0.10),
    "black_pro_mist" to DiffusionShape(16.0,  95.0,  380.0, 0.40, 0.47, 0.13),
    "pro_mist"       to DiffusionShape(14.0, 150.0,  650.0, 0.28, 0.42, 0.30),
    "cinebloom"      to DiffusionShape(20.0, 200.0, 1000.0, 0.22, 0.30, 0.48),
)

private fun shapeOf(family: String): DiffusionShape =
    DIFFUSION_SHAPES[family] ?: DIFFUSION_SHAPES.getValue("black_pro_mist")

/**
 * [r102] 归一化后三层各占多少（和为 1）—— 镜像 `resolve_family()`：
 *
 *     w_i = 原厂占比_i × 强度_i，再除以 (w_c + w_h + w_b)
 *
 * 三层都为 0 时引擎 `total <= 0` 直接退回原厂形状，所以这里也必须显示原厂，
 * 否则界面写着 0/0/0、画面却是标准镜片，两边就对不上了。
 */
private fun diffusionSplit(c: DiffusionCfg): Triple<Float, Float, Float> {
    val s = shapeOf(c.family)
    val wc = s.coreW * kotlin.math.max(c.coreIntensity, 0f).toDouble()
    val wh = s.haloW * kotlin.math.max(c.haloIntensity, 0f).toDouble()
    val wb = s.bloomW * kotlin.math.max(c.bloomIntensity, 0f).toDouble()
    val total = wc + wh + wb
    if (total <= 0.0) return Triple(s.coreW.toFloat(), s.haloW.toFloat(), s.bloomW.toFloat())
    return Triple((wc / total).toFloat(), (wh / total).toFloat(), (wb / total).toFloat())
}

/**
 * 星芒（[r99]）。和柔光镜是**两件事**：柔光镜把高光糊成一团光晕，星芒把高光
 * 拉成十字射线。引擎里它不是 PSF 表里的一支，而是 `node_star_filter` 里两个
 * 各向异性一维高斯（沿射线长、横跨射线窄）相加，所以物理上是衍射而不是散射。
 *
 * `length` = 1 时射线约画幅短边的 12%，与镜头焦距无关 —— 星芒本来就是滤片
 * 上刻的槽决定的，跟镜头无关。
 */
data class StarFilterCfg(
    val active: Boolean = false,
    val strength: Float = 0.6f, // 0–2，一条射线有多亮（引擎侧 g = 0.075×strength）
    val length: Float = 1f,     // 0.25–4，射线长度倍数
)

/** 四支柔光镜的显示名，顺序与引擎 `diffusion::families()` 一致。 */
val DIFFUSION_FAMILIES: List<Pair<String, String>> = listOf(
    "black_pro_mist" to "黑柔",
    "pro_mist" to "白柔",
    "glimmerglass" to "微光",
    "cinebloom" to "漫射",
)

/** 分组名 → 厂商。分组名由 MainActivity 里的 StockGroup 决定，形如 "Kodak 彩色负片"。 */
private fun stockMaker(name: String): String = when {
    name.startsWith("Kodak") -> "Kodak"
    name.startsWith("Fujifilm") -> "Fujifilm"
    name.startsWith("CineStill") -> "CineStill"
    name.contains("黑白") -> "黑白"
    else -> name.substringBefore(' ')
}

/** 分组名 → 系列（去掉厂名前缀）。chip 上要短，所以把几个长的收一下。 */
private fun stockKind(name: String): String =
    name.removePrefix(stockMaker(name)).trim().let {
        when (it) {
            "反转片" -> "反转"
            "Endura 相纸" -> "Endura"
            "Vision 印片" -> "Vision"
            "银盐相纸" -> "黑白相纸"
            else -> it
        }
    }

/** 分类 chip 上的短名：分组全名在网格标题里仍会完整显示，chip 只负责"跳过去"。 */
private fun shortStockGroup(name: String): String = when (name) {
    "Kodak 彩色负片" -> "Kodak 彩色"
    "Kodak 反转片" -> "Kodak 反转"
    "Kodak 电影卷" -> "Kodak 电影卷"
    "Fujifilm 彩色负片" -> "Fuji 彩色"
    "Fujifilm 反转片" -> "Fuji 反转"
    "Fujifilm 电影卷" -> "Fuji 电影卷"
    "CineStill 去碳层" -> "CineStill"
    "黑白银盐胶片" -> "黑白胶片"
    "Kodak Endura 相纸" -> "Endura"
    "Fujifilm 相纸" -> "Fuji 相纸"
    "Kodak Vision 印片" -> "Vision"
    "黑白银盐相纸" -> "黑白相纸"
    else -> name
}

/**
 * 胶片 / 相纸选择（r14 重做）。
 *
 * 旧版：一条白胶囊分段控件 + 一排品牌 chip + 4 列 52dp 缩略图 + 一条曝光滑杆，全挤在
 * 320dp 高的固定卡片里 —— 26 个胶片只能看到 8 个，名字 9~10sp 基本靠猜。
 *
 * 新版按"看片台"（light table）的顺序组织：
 *   ① 一级切换「胶片 / 相纸」用文字 + 滑动下划线（UnderlineTabs）；
 *   ② 品牌系列用 chip，横向滚动，不再和一级切换抢视觉；
 *   ③ 主体是 3 列**接触印相**网格：缩略图更大（约 100dp 见方），名字允许两行，
 *      选中的那一格描琥珀细边 + 名字变琥珀 —— "从印相样张里挑一张"的感觉；
 *   ④ 底部固定一条曝光补偿，等宽读数 + 刻度滑杆（带回位钮）。
 *
 * 交互逻辑（回调、section/漫游规则、直扫底片开关）与旧版逐字一致，只换了呈现。
 */
@Composable
fun FilmPaperTab(
    thumbCache: Map<String, Bitmap>,
    section: Int, onSection: (Int) -> Unit,
    filmVariant: String, onFilmVariant: (String) -> Unit,
    printVariant: String, onPrintVariant: (String) -> Unit,
    /** [r93] 黑白相纸的号数（MULTIGRADE 的键）。只在选了黑白纸时才显示那一排。 */
    bwGrade: String = BW_GRADE_DEFAULT, onBwGrade: (String) -> Unit = {},
    scanFilm: Boolean, onScanFilm: (Boolean) -> Unit,
    diActive: Boolean, onDi: (Boolean) -> Unit,
    /** r171：正片免纸。开 + 正片时自动直扫，关则相纸路径。 */
    autoScanPositive: Boolean = false, onAutoScanPositive: (Boolean) -> Unit = {},
    isPositiveFilm: Boolean = false,
    exposureEv: Float, onEvChange: (Float) -> Unit, onEvCommit: () -> Unit,
    filmTrueColor: Boolean, onFilmTrueColor: (Boolean) -> Unit,
    /** 当前屏幕上真正显示的那批型号 —— 缩略图只渲这些。 */
    onVisible: (List<String>) -> Unit = {},
    reduceMotion: Boolean,
    /** [r113] 胶片 / 相纸 已经提到一级页签，页内不再重复一行子页签。 */
    showSubtabs: Boolean = true,
    /** [r157] 空状态：格子改画胶片包装盒，不渲染彩条测试帧。 */
    usePackageArt: Boolean = false,
    /** [第3轮] 胶片页外壳样式：3 列 112dp 胶片盒封面，撤掉底部曝光滑杆。 */
    shelfStyle: Boolean = false,
    modifier: Modifier = Modifier,
) {
    // section = 0 胶片, 1 相纸。
    //
    // [r106] 品牌系列不再占一行 chip：系列名变成网格里的**分组标题**。
    // 原来那行 chip 的唯一作用是"过滤到一个品牌"，可它同时把 26 支片压成一条横向
    // 滚动条：既看不见全部，又白花 40dp 高度。改成一张网格 + 分组标题之后，
    // 一眼看到全部型号、层级从四层降到三层、半开档多出将近一整行缩略图。
    val groups = if (section == 0) FILM_GROUPS else PRINT_GROUPS
    val activeVariant = if (section == 0) filmVariant else printVariant

    // ---- 两级筛选：厂商 → 系列（r146）----
    //
    // 原来是一排 8 个分类胶囊（Kodak 彩色 / Kodak 反转 / Kodak 电影卷 / Fuji 彩色…），
    // 横向滚动、字还被截断。122 支片摊在里面，用户原话是「难以找到想要的胶片」。
    // 现在先按**厂商**分一档（4 个，一屏放得下），再按该厂商的**系列**分一档（≤3 个）。
    // 任意一支片最多两次点击，每次只看得到 ≤32 格 —— 顺带把缩略图渲染量从 122 张
    // 降到 30 张上下（见 MainActivity 的 onVisible）。
    //
    // 默认落在**当前选中那支片所在的厂/系列**：打开面板第一眼就能看到自己正在用的片。
    val makers = remember(groups) { groups.map { stockMaker(it.name) }.distinct() }
    var maker by remember(section) {
        mutableIntStateOf(
            groups.firstOrNull { g -> g.variants.any { it.id == activeVariant } }
                ?.let { g -> makers.indexOf(stockMaker(g.name)) }?.coerceAtLeast(0) ?: 0
        )
    }
    val makerGroups = remember(groups, maker) {
        groups.filter { stockMaker(it.name) == makers[maker.coerceIn(makers.indices)] }
    }
    var kind by remember(section, maker) { mutableIntStateOf(0) }
    val shownGroups = remember(makerGroups, kind) {
        listOf(makerGroups[kind.coerceIn(makerGroups.indices)])
    }
    val all = remember(shownGroups) { shownGroups.flatMap { it.variants } }
    // 告诉外面"现在库里真正在屏幕上的有哪些" —— 缩略图只渲这些
    LaunchedEffect(shownGroups) { onVisible(shownGroups.flatMap { g -> g.variants.map { it.id } }) }

    // [r108] 首屏错峰只在"刚切到这一页"那 420ms 内有效。之后滚动带进来的格子直接出现 ——
    // 边滚边淡入是很"廉价"的动效：它把滚动这件连续的事切成了很多个独立的小动画。
    var revealOn by remember(section) { mutableStateOf(true) }
    LaunchedEffect(section) {
        kotlinx.coroutines.delay(420)
        revealOn = false
    }

    // [r49.2] 网格到底有没有图可画：一行日志说清「几格 / 缓存几张 / 缺几格」。
    // 用户报"小预览没有了"时，这一行能立刻分出是**没渲出来**还是**没画上去** ——
    // 前者看 thumb 日志，后者看这里（缓存有、缺口 0，却还是空格子 = 绘制层的问题）。
    LaunchedEffect(section, all.size, thumbCache.size) {
        if (all.isEmpty()) return@LaunchedEffect
        val miss = all.count {
            thumbCache[if (section == 0) "${it.id}@$printVariant" else "$filmVariant@${it.id}"] == null
        }
        Diagnostics.log("thumb", "网格 section=$section ${all.size} 格 · 缓存 ${thumbCache.size} 张 · 缺 $miss")
    }

    Column(modifier.fillMaxWidth().fillMaxHeight()) {
        if (showSubtabs) {
            UnderlineTabs(
                labels = listOf("胶片", "相纸"), index = section,
                onSelect = onSection,
                reduceMotion = reduceMotion, dense = true,
            )
        }

        // ---- 出片方式（相纸页）：这一页「怎么出片」只占一行 ----
        //
        // 胶片页的「校色 / 原色」已经搬进下面的筛选摘要行（r148）—— 它和"挑哪支片"
        // 是同一件事，各占一行时两行加起来 50dp，正是照片放大时被压掉的那部分。
        if (section == 1) {
            // 出片方式是一个**三选一**，不是两个开关。
            //
            // 相纸 / 直扫底片 / 数字中间片在引擎里就是互斥的（scan_film 优先于 DI，
            // DI 又完全绕过相纸）。以前用两块"选项牌"表达，还得靠一行小字解释
            // "打开会先关掉直扫" —— 那是把一条规则写成了文案。三段 chip 直接把
            // 规则画出来：永远只有一段亮着，点哪段就是哪段。
            // [r171.9.9] 出片三选一 + 正片免纸合并成一行。
            //
            // r171.1 曾把「正片免纸」拆成独立整行（两行说明+开关，40dp 高），
            // 理由是和三选一挤一行会把标签压小。但实测那一整行占掉了胶片页
            // 顶部最值钱的位置，而且说明文字大部分时候是灰的"当前不适用"。
            // 现在三选一用 cellWidth 固定、fill=false，右边本来就有留白 ——
            // 把开关收进同一行右端（贴右边界），标签缩成「免纸」两字，
            // 适用性靠置灰表达，不再用一整行文案解释。
            Row(
                Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("出片", color = Dv.label2, fontSize = Dv.Type.body.sp)
                Spacer(Modifier.width(10.dp))
                // [r130] 三选一同样收成一条分段条，一体性和「色彩」那排一致。
                // 互斥关系由 index 表达（永远只有一段亮），不再用文案解释。
                val outIndex = if (scanFilm) 1 else if (diActive) 2 else 0
                UnderlineTabs(
                    labels = listOf("相纸", "直扫", "中间片"),
                    index = outIndex,
                    onSelect = { i ->
                        val wantScan = i == 1
                        val wantDi = i == 2
                        if (scanFilm != wantScan) onScanFilm(wantScan)
                        if (diActive != wantDi) onDi(wantDi)
                    },
                    reduceMotion = reduceMotion, compact = true, fill = false,
                    cellWidth = 52.dp,
                )
                Spacer(Modifier.weight(1f))
                // 正片免纸：贴右边界，标签与开关同一基线；非反转片时置灰。
                Text("免纸",
                    color = if (isPositiveFilm) Dv.label2 else Dv.label4,
                    fontSize = Dv.Type.micro.sp)
                Spacer(Modifier.width(6.dp))
                DvToggle(autoScanPositive, onAutoScanPositive,
                    enabled = isPositiveFilm, desc = "正片免纸")
            }
            // 只在真的生效时用一行 Hint 说明；原来那句常驻的"当前不适用"删掉。
            if (autoScanPositive && isPositiveFilm) {
                Hint("选反转片自动跳过相纸直扫；关掉则可用相纸印反转片。",
                    Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 2.dp), maxLines = 1)
            }
            when {
                scanFilm -> Hint(
                    "跳过相纸：看到的是底片本身，负像已翻正",
                    Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 2.dp), maxLines = 1,
                )
                diActive -> Hint(
                    "跳过印相：平淡中性，换哪张相纸都不影响画面",
                    Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 2.dp), maxLines = 1,
                )
                // 黑白相纸的号数（Multigrade 00–5）。
                //
                // 只在真的会印相时出现 —— 直扫和中间片都绕开了相纸，那时候给一排
                // 号数只会让人以为点了有用。号数不是"滤镜强度"：它同时改 m/y 滤片
                // 和印相曝光（见 MULTIGRADE），换号之后中灰仍然钉在同一处。
                isBwPaper(printVariant) -> Row(
                    Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("号数", color = Dv.label2, fontSize = Dv.Type.body.sp, letterSpacing = 0.2.sp)
                    Spacer(Modifier.width(8.dp))
                    Row(
                        Modifier.weight(1f).padding(vertical = 3.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        MULTIGRADE.keys.forEach { k ->
                            DvChip(k, bwGrade == k, { onBwGrade(k) }, size = 11, dense = true)
                        }
                    }
                }
            }
        }

        // [r126] 分类行：品牌/类型一眼可达，点完只显示那一组。
        // [r129] 两处修正（用户原话：「分类胶囊小一点，阴影太突兀，像一刀切」）：
        //  1. `dense = true` —— 这是一排**筛选项**，不是主操作，比上面的「色彩 /
        //     出片」那一排再小一档；整行高度因此从 33dp 降到 26dp 左右。
        //  2. 上下各留 3dp。水平滚动容器会把内容裁到自己的边界上，而这一行的高度
        //     就等于胶囊的高度 —— 投影上下两截全在裁剪区外，于是每一枚胶囊的
        //     影子都被切成两条横线。留出余量之后影子才有地方散开。
        // ---- 筛选：一条摘要行，点开才把两级选择推出来（r147）----
        //
        // r146 把分类拆成"厂商 / 系列"两排常驻，代价是**两行高度**常年在账上：
        // 照片一放大、面板一压，下面的选项和缩略图就被挤成一条。用户原话是
        // 「放大的时候下方选项会被压缩得很小，难以查看和选择」。
        //
        // 现在收成一条摘要行：`筛选   Kodak · 彩色负片   12 支  ⌄`。点它展开两排，
        // 再点收回；选完一支片自动收回（那时候人要看的是缩略图，不是筛选项）。
        // 收起时省下约 26dp 全给网格，展开时是把网格往下推 —— 不是把它压扁。
        var filterOpen by remember(section) { mutableStateOf(false) }
        val curMaker = makers[maker.coerceIn(makers.indices)]
        val curKind = makerGroups.getOrNull(kind.coerceIn(makerGroups.indices))
            ?.let { stockKind(it.name) }.orEmpty()
        Row(
            Modifier.fillMaxWidth()
                .padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 5.dp, bottom = 1.dp)
                .clip(RoundedCornerShape(9.dp))
                .iosTap(pressDim = 0.45f, haptic = true) { filterOpen = !filterOpen }
                .padding(horizontal = 2.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("筛选", color = Dv.label2, fontSize = Dv.Type.body.sp, letterSpacing = 0.2.sp)
            Spacer(Modifier.width(10.dp))
            Text(
                if (curKind.isNotEmpty()) "$curMaker · $curKind" else curMaker,
                color = Dv.label1, fontSize = Dv.Type.body.sp,
                fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            // 校色 / 原色：从独立一行搬到这里（r148）。它是"这一组片子怎么显示"，
            // 和筛选同一件事，挤在右端正好；cellWidth 收到 34dp，两格共 68dp。
            if (section == 0) {
                UnderlineTabs(
                    labels = listOf("校色", "原色"),
                    index = if (filmTrueColor) 1 else 0,
                    onSelect = { onFilmTrueColor(it == 1) },
                    reduceMotion = reduceMotion, compact = true, fill = false,
                    cellWidth = 34.dp,
                )
                Spacer(Modifier.width(8.dp))
            } else {
                Text("${all.size} 支", color = Dv.label3, fontSize = Dv.Type.micro.sp)
                Spacer(Modifier.width(6.dp))
            }
            ProGlyph(
                ProIcon.Chevron, Dv.label3,
                Modifier.size(9.dp).graphicsLayer { rotationZ = if (filterOpen) 90f else -90f },
            )
        }
        AnimatedVisibility(
            visible = filterOpen,
            enter = expandVertically(tween(170)) + fadeIn(tween(120)),
            exit = shrinkVertically(tween(140)) + fadeOut(tween(80)),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth()
                        .padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("厂商", color = Dv.label2, fontSize = Dv.Type.body.sp, letterSpacing = 0.2.sp)
                    Spacer(Modifier.width(10.dp))
                    DvPickerBar(
                        labels = makers,
                        index = maker.coerceIn(makers.indices),
                        onSelect = { maker = it; kind = 0 },
                        modifier = Modifier.weight(1f),
                        reduceMotion = reduceMotion,
                    )
                }
                // 该厂商只有一个系列时（CineStill / 黑白）这一排不出现，省一行高度
                if (makerGroups.size > 1) {
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 4.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("系列", color = Dv.label2, fontSize = Dv.Type.body.sp, letterSpacing = 0.2.sp)
                        Spacer(Modifier.width(10.dp))
                        DvPickerBar(
                            labels = makerGroups.map { stockKind(it.name) },
                            index = kind.coerceIn(makerGroups.indices),
                            onSelect = { kind = it },
                            modifier = Modifier.weight(1f),
                            reduceMotion = reduceMotion,
                        )
                    }
                }
                if (section == 0) {
                    Hint(
                        if (filmTrueColor)
                            "原色：各片保留自身色偏 · 点「校色」按彩扩机配平"
                        else
                            "彩扩机会把每支片修成同一个中性色 · 点「原色」看各支的差别",
                        Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 2.dp),
                        maxLines = 1,
                    )
                }
            }
        }

        if (all.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("暂无型号", color = Dv.label3, fontSize = 13.sp)
            }
        } else {
            Box(Modifier.weight(1f)) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    shownGroups.forEach { g ->
                        // 分组标题占满一行：品牌名 + 一条向右淡出的发丝线。
                        // 它替代了原来的品牌 chip 行 —— 信息一样，但不占固定高度。
                        item(span = { GridItemSpan(maxLineSpan) }, key = "head-${g.name}") {
                            Row(
                                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Label(g.name, color = Dv.label3, size = 11f, spacing = 0.6f)
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    Modifier.weight(1f).height(1.dp)
                                        // [r122] 白 70% 的分组线在米白底上不存在。
                                        .background(Color.Black.copy(alpha = 0.08f))
                                )
                            }
                        }
                        itemsIndexed(
                            g.variants, key = { _, v -> v.id },
                        ) { idx, v ->
                            val sel = v.id == activeVariant
                            // 选完一支片就把筛选面板收回去：这时候人要的是网格高度，
                            // 不是继续挑厂商（r147）。
                            val onClick = {
                                if (section == 0) onFilmVariant(v.id) else onPrintVariant(v.id)
                                filterOpen = false
                            }
                            // [第3轮] 胶片页外壳样式：四套底盒模板 + 叠印 + 1.5dp 琥珀外圈；
                            // 其余筛选 / 选片回调与上面完全一致，不改任何内部逻辑。
                            if (shelfStyle) {
                                // [第 10 轮] 与旧版 FilmThumb 同一套缓存键与近邻回退：
                                // 导入照片后每格盒面标签窗里显示该胶片 / 相纸对应的色调缩略图。
                                val me = v.id
                                // usePackageArt=true = 还没导入照片：保持本次新胶片盒默认图标，
                                // 不把引擎测试帧的彩虹占位塞进盒面标签窗。
                                val thumbBmp = if (usePackageArt) null else
                                    thumbCache[if (section == 0) "$me@$printVariant" else "$filmVariant@$me"]
                                        ?: thumbCache.entries.firstOrNull {
                                            (if (section == 0) it.key.substringBefore('@') else it.key.substringAfter('@')) == me
                                        }?.value
                                FilmShelfCard(
                                    id = v.id, label = v.label, selected = sel,
                                    reduceMotion = reduceMotion, onClick = onClick,
                                    slot = idx % 3, thumb = thumbBmp,
                                )
                                return@itemsIndexed
                            }
                            // [r114] 双片（胶片 / 相纸）的选中态。
                            //
                            // 四代改过四次：琥珀描边 → 1px 白框 → 白框 + 朱红底条。
                            // 每一次都在加"标记"，原因是**缩略图本身是一张照片**——
                            // 照片的边框画得越重，它越像被裁进一个框里，而不是"一张片子"。
                            //
                            // 这一代不加东西了，改**厚度**：选中时圆角缩略图外面套一圈
                            // 2dp 琥珀环，未选只有 1dp 的 6% 白边。环是"框住"，不是"贴条"，
                            // 和圆角同曲率，所以看起来像这张片子被一束光照亮了边。
                            val borderC by animateColorAsState(
                                if (sel) Dv.accent else Dv.Surface.flat,
                                fluidSpec(reduceMotion))
                            val borderW by animateDpAsState(if (sel) 2.dp else 1.dp, fluidSpec(reduceMotion))
                            // 只有描边和文字变色，缩略图本身不缩放：一格格图在滚动，缩放会显得很吵
                            //
                            // [r108] 首次进场错峰（见 RevealOnEnter）：34 格同一帧全亮等于
                            // "它们一直就在那儿"。每格晚 34ms、从下方 10dp 浮上来，整组
                            // 300ms 内落定 —— 这是"内容被端上来"和"背景变了"的差别。
                            // enabled 在 420ms 后关掉：之后滚动带进来的格子不该再演一遍。
                            RevealOnEnter(
                                index = idx, enabled = revealOn, modifier = Modifier.fillMaxWidth(),
                            ) {
                            Column(Modifier.fillMaxWidth()
                                .iosTap(pressScale = 0.96f, pressDim = 0.9f, haptic = true, onClick = onClick)) {
                                Box(Modifier.fillMaxWidth().aspectRatio(1f)
                                    .clip(RoundedCornerShape(Dv.rTile))
                                    .background(Dv.Surface.sunken)
                                    .border(borderW, borderC, RoundedCornerShape(Dv.rTile))) {
                                    // 只有缩略图这一条路（r49.2 删掉了那条永远为 null 的
                                    // 「实拍小样」支路，它的 128 px 请求会被引擎范围校验拒掉）
                                    FilmThumb(
                                        cache = thumbCache,
                                        id = if (section == 0) "${v.id}@$printVariant" else "$filmVariant@${v.id}",
                                        byFilm = section == 0,
                                        // 空状态画包装盒；相纸页画相纸自己的包装（用 filmPackage 的兜底样式）
                                        placeholderId = if (usePackageArt) v.id else null,
                                    )
                                }
                                Spacer(Modifier.height(5.dp))
                                // [r148.1] 片名按 " · " 拆成主名 + 后缀两行，定高 28dp。
                                //
                                // 之前是"单行 + 省略号"：长名字被切成 "…增"，而后缀恰恰
                                // 是区分同型号不同乳剂的唯一线索（Push 1 增感 / 自然色 /
                                // 鲜艳）。直接放开成两行更糟 —— 断行会落在词中间，第二行
                                // 只剩一个"感"字；而且两行的格子比一行的顶得下一排参差不齐。
                                // 现在主名一行、后缀一行（后缀略小略淡），高度固定，
                                // 三列永远对齐，也不会把词切断。
                                val nameDot = v.label.indexOf(" · ")
                                val mainName = if (nameDot > 0) v.label.substring(0, nameDot) else v.label
                                val subName = if (nameDot > 0) v.label.substring(nameDot + 3) else ""
                                Column(Modifier.fillMaxWidth().height(28.dp)) {
                                    Text(
                                        mainName,
                                        color = if (sel) Dv.label1 else Dv.label2,
                                        fontSize = 11.sp, lineHeight = 13.5.sp,
                                        fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal,
                                        letterSpacing = 0.2.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Start,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    if (subName.isNotEmpty()) {
                                        Text(
                                            subName,
                                            color = Dv.label3,
                                            fontSize = 9.5.sp, lineHeight = 12.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Start,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(5.dp))
                            }
                            }
                        }
                    }
                }
                // 底部渐隐：被裁掉的残行柔和隐去（与底色同色，不再硬切一刀）
                // [r122] 终点改成半透明：面板现在是玻璃，用不透明的 Dv.panel 收尾
                // 会在底部压出一条实色带，和上面的玻璃差一格色。
                // [r125] 0.86 → 0.32。真机上这条渐变压在曝光滑杆上方，读成一道
                // 横贯面板的色阶断层（用户："调曝光那条栏破坏了整体性，好像断层"）。
                // 渐隐的作用是让被裁掉的残行软下去，0.32 已经够；再浓就变成
                // 一条盖在玻璃上的实色带，反而把面板和曝光行切成两块。
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(30.dp)
                    .background(Brush.verticalGradient(
                        listOf(Color.Transparent, Dv.panel.copy(alpha = 0.32f)))))
            }
        }

        // [第3轮] 曝光滑杆搬到「调色」页作主角，胶片页不再出现（也不放回到默认值按钮）
        if (!shelfStyle) {
        // ---- 胶片曝光：一行装完（r106）----
        //
        // 以前是 ParamRow(20dp) + 48dp 滑杆 = 70dp 的固定开销，占掉了半开档里
        // 唯一能放缩略图的地方。现在读数、滑杆、回位钮挤进同一行 44dp：
        // 「曝光」标签 → 细轨 → 等宽读数（自带回位点）。
        // compact 档的滑杆永不画刻度（见 TickerSlider）：它旁边已经有读数了。
        Row(
            Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("曝光", color = Dv.label2, fontSize = Dv.Type.body.sp, letterSpacing = 0.2.sp)
            Spacer(Modifier.width(8.dp))
            TickerSlider(
                value = exposureEv, onValueChange = onEvChange, onValueChangeFinished = onEvCommit,
                valueRange = -3f..3f, snapStep = 0.25f, majorStep = 1f, reduceMotion = reduceMotion,
                default = 0f, compact = true, modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            Box(Modifier.width(42.dp), contentAlignment = Alignment.CenterEnd) {
                Mono(
                    "%+.2f".format(exposureEv),
                    color = if (kotlin.math.abs(exposureEv - 0f) > 0.01f) Dv.accent else Dv.label3,
                    size = 12.5f,
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        } // if (!shelfStyle)
    }
}

/**
 * 网格里的一格缩略图。
 *
 * r17 之前，缓存没命中时这里会退回**未经冲洗的原片**。于是每次切「胶片/相纸」，
 * 新 key 全都未命中，整片格子先闪一遍原片、再逐张跳成成片 —— 就是"点一下颜色
 * 变一下"的来源。现在三条规则：
 *  1. 绝不拿原片顶替成片。宁可先空着，也不要在成片的位置放一张没冲洗的图；
 *  2. 同一支胶片（或同一张相纸）在另一半组合下的旧图可以先用 —— 换相纸时色差
 *     只有一点点，比原片接近得多；新图到了再淡入；
 *  3. 到位时 180ms 淡入，不再硬切。
 */
@Composable
private fun FilmThumb(cache: Map<String, Bitmap>, id: String, byFilm: Boolean,
                      placeholderId: String? = null) {
    // r157：空状态（还没导入照片）时，格子里画真实胶片包装盒，
    // 不再是引擎用彩条测试帧渲出来的那片彩虹。用 Layout 层判断而非改 thumbSrc，
    // 这样导入真照片后同一套缩略图逻辑原样接管，不碰现有渲染路径。
    if (placeholderId != null) {
        FilmPackageArt(placeholderId, Modifier.fillMaxSize(0.82f), showSpeed = true)
        return
    }
    // key 是 "胶片@相纸"。胶片页每格换的是胶片（比前缀），相纸页每格换的是相纸（比后缀）——
    // 弄反了的话，相纸页 8 格的前缀都是同一支胶片，会全都命中同一张图。
    val me = if (byFilm) id.substringBefore('@') else id.substringAfter('@')
    val exact = cache[id]
    val near = if (exact == null)
        cache.entries.firstOrNull {
            (if (byFilm) it.key.substringBefore('@') else it.key.substringAfter('@')) == me
        }?.value else null
    val target = exact ?: near

    // 记住上一张真渲出来的图：新组合还没好时先用它顶着，别闪成空白
    val last = remember(id) { mutableStateOf<Bitmap?>(null) }
    SideEffect { if (target != null && target !== last.value) last.value = target }
    val shown = target ?: last.value

    val m = Modifier.fillMaxSize()
    if (shown != null) {
        Crossfade(shown, animationSpec = tween(180), label = "thumb") { b ->
            Image(b.asImageBitmap(), id, m, contentScale = ContentScale.Crop)
        }
    } else {
        // 真的还没有任何图（刚导入 / 引擎失败）：一块暗房色的空片位
        Box(m.background(Brush.verticalGradient(listOf(Dv.panelRaised, Dv.panel))))
    }
}

// ---------------------------------------------------------------------------
/**
 * 磨损：过片与扫描留在片基上的尘、纤维、划痕。
 *
 * r171.9.23 这五项原来是平铺的五个滑杆，看起来像五种互不相干的效果 ——
 * 实际上「尘粒大小 / 痕迹浓度 / 纤维比例 / 划痕」都是**同一件事的四个轴**：
 * 数量是 0 时另外四个一个像素都画不出来。平铺会让人以为"先调大小再说"，
 * 调完发现没变化，再回头找数量。
 *
 * 所以收成一组：标题行常驻（带状态），「数量」常驻（它就是这个效果的开关），
 * 四个形态参数收在下面，展开才出现。
 */
@Composable
private fun DebrisBlock(
    debris: Float, onDebris: (Float) -> Unit, onDebrisCommit: () -> Unit,
    size: Float, onSize: (Float) -> Unit, onSizeCommit: () -> Unit,
    strength: Float, onStrength: (Float) -> Unit, onStrengthCommit: () -> Unit,
    fiber: Float, onFiber: (Float) -> Unit, onFiberCommit: () -> Unit,
    scratch: Float, onScratch: (Float) -> Unit, onScratchCommit: () -> Unit,
    open: Boolean, onOpen: (Boolean) -> Unit,
    reduceMotion: Boolean,
) {
    val on = debris > 0.001f || scratch > 0.001f
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Dv.rTile))
                .iosTap(pressDim = 0.8f) { onOpen(!open) }
                .padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 5.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("尘粒", color = Dv.label2, fontSize = 13.sp, letterSpacing = 0.4.sp)
            Spacer(Modifier.width(7.dp))
            Label(
                when {
                    !on -> "干净"
                    scratch > 0.001f -> "尘 %.2f · 痕 %.2f".format(debris, scratch)
                    else -> "尘 %.2f".format(debris)
                },
                color = if (on) Dv.label2 else Dv.label3, size = 10.5f,
            )
            Spacer(Modifier.weight(1f))
            Text(if (open) "收起" else "展开", color = Dv.label3, fontSize = 11.sp,
                modifier = Modifier.padding(start = 8.dp, end = 2.dp))
        }
        // 数量常驻：它是这一组的总开关，藏起来等于让人先猜。
        ParamBlock("数量", "%.2f".format(debris), note = "dust") {
            TickerSlider(value = debris, onValueChange = onDebris,
                onValueChangeFinished = onDebrisCommit, valueRange = 0f..3f, snapStep = 0.05f,
                majorStep = 0.5f, reduceMotion = reduceMotion, default = 0f)
        }
        AnimatedVisibility(
            visible = open,
            enter = fadeIn(tween(if (reduceMotion) 0 else 160)) +
                    expandVertically(tween(if (reduceMotion) 0 else 220)),
            exit = fadeOut(tween(if (reduceMotion) 0 else 110)) +
                   shrinkVertically(tween(if (reduceMotion) 0 else 160)),
        ) {
            Column(Modifier.fillMaxWidth()) {
                ParamBlock("尘粒大小", "%.2f×".format(size), note = "grain size") {
                    TickerSlider(value = size, onValueChange = onSize,
                        onValueChangeFinished = onSizeCommit, valueRange = 0.2f..3f, snapStep = 0.05f,
                        majorStep = 0.5f, reduceMotion = reduceMotion, default = 1f)
                }
                ParamBlock("痕迹浓度", "%.2f×".format(strength), note = "density") {
                    TickerSlider(value = strength, onValueChange = onStrength,
                        onValueChangeFinished = onStrengthCommit, valueRange = 0f..3f, snapStep = 0.05f,
                        majorStep = 0.5f, reduceMotion = reduceMotion, default = 1f)
                }
                ParamBlock("纤维比例", "%.2f".format(fiber), note = "fibres") {
                    TickerSlider(value = fiber, onValueChange = onFiber,
                        onValueChangeFinished = onFiberCommit, valueRange = 0f..1f, snapStep = 0.02f,
                        majorStep = 0.25f, reduceMotion = reduceMotion, default = 0.5f)
                }
                ParamBlock("划痕", "%.2f".format(scratch), note = "scratches") {
                    TickerSlider(value = scratch, onValueChange = onScratch,
                        onValueChangeFinished = onScratchCommit, valueRange = 0f..3f, snapStep = 0.05f,
                        majorStep = 0.5f, reduceMotion = reduceMotion, default = 0f)
                }
            }
        }
    }
}

// 调校页（格式 / 影调 / 片边 / 日期 / 暗房 / 细节 / 相机）
// ---------------------------------------------------------------------------

/**
 * "调校"页（r14 重做）。
 *
 * 旧版是**一条四十多个控件的长滚动**：格式、画幅、颗粒、光晕、片边、日期后背、暗房、
 * 胶片细节、相机全平铺，找"预闪"要滑三屏，而且永远不知道下面还有没有。
 *
 * 新版折成 7 个分组，一屏就能看见全部标题，点开哪组看哪组（可多组同时展开）：
 *   画幅 · 影调 · 片边 · 日期 · 暗房 · 细节 · 相机
 *
 * 每个分组标题右侧直接放**该组的开关/状态**（片边开没开、日期开没开、当前片幅），
 * 不用点进去才知道。控件本身只换了外观，所有回调与取值路径一字未改。
 */

@Composable
fun FormatTab(
    formatIdx: Int, onFormat: (Int) -> Unit,
    antihalationRemoved: Boolean, onAntihalation: (Boolean) -> Unit,
    halation: Float, onHalationChange: (Float) -> Unit, onHalationCommit: () -> Unit,
    grain: Float, onGrainChange: (Float) -> Unit, onGrainCommit: () -> Unit,
    // [r171.9.21] 颗粒的另外两个轴：大小与柔和度（都是倍率，1 = 该片本来的样子）
    grainSize: Float, onGrainSizeChange: (Float) -> Unit, onGrainSizeCommit: () -> Unit,
    grainSoft: Float, onGrainSoftChange: (Float) -> Unit, onGrainSoftCommit: () -> Unit,
    /**
     * 这支胶片自己的颗粒度（[StockGrain.own]）。界面要显示的是**乘完之后**的
     * 有效值，否则用户拿 Tri-X 调 1× 会以为"颗粒没变" —— 其实是滑杆值没变、
     * 有效值从 1.00 变成 1.70 了。
     */
    grainOwn: Float,
    // [r38] 负片反差（引擎的 density_curve_gamma）。属 SHOOT 层，改一次要重冲负片，
    // 所以和「胶片曝光」一样：拖动只改数值，松手才真渲。
    densityGamma: Float, onDensityGamma: (Float) -> Unit, onDensityGammaCommit: () -> Unit,
    // [r98] 柔光镜。SHOOT 层：换镜子、加强度都是"换一片玻璃"，所以拖动只改数值，
    // 松手才重冲负片；只有开关和换型号立即渲（那两下本来就该有反馈）。
    diffusion: DiffusionCfg, onDiffusion: (DiffusionCfg) -> Unit, onDiffusionCommit: () -> Unit,
    star: StarFilterCfg, onStar: (StarFilterCfg) -> Unit, onStarCommit: () -> Unit,
    // [r43] 解码曲线（场景侧）
    sceneCurve: SceneCurve.Cfg, onSceneCurve: (SceneCurve.Cfg) -> Unit,
    sceneApplied: Boolean,
    /** RAW 的像素在 native 会话里，Java 侧拿不到 → 这条曲线对 RAW 不生效，UI 要如实禁用 */
    sceneSupported: Boolean,
    /** 松手就重算（r49.3）：滑杆的 onValueChangeFinished 调它，不用再去点「应用」 */
    onSceneCommit: () -> Unit,
    onApplySceneCurve: () -> Unit,
    // [r43] 叠片：双重曝光 / 半格组
    pairActive: Boolean, compositeBusy: Boolean,
    onDoubleExposure: () -> Unit, onHalfFramePair: () -> Unit, onPairOff: () -> Unit,
    canUndoComposite: Boolean, onUndoComposite: () -> Unit,
    overscanActive: Boolean, onOverscanActive: (Boolean) -> Unit,
    overscanFormat: String, onOverscanFormat: (String) -> Unit,
    /** 打开取景页：片门固定，画面可拖动/缩放（写回 geometry_crop 的中心与倍率） */
    onOpenFrame: () -> Unit,
    overscanFog: Float, onOverscanFog: (Float) -> Unit, onOverscanFogCommit: () -> Unit,
    overscanLeaks: Float, onOverscanLeaks: (Float) -> Unit, onOverscanLeaksCommit: () -> Unit,
    // [r171.9.21] 漏光的两组：贴孔亮边（强度 + 扩散）与全片柔晕
    osPerfGlow: Float, onOsPerfGlow: (Float) -> Unit, onOsPerfGlowCommit: () -> Unit,
    osPerfSpread: Float, onOsPerfSpread: (Float) -> Unit, onOsPerfSpreadCommit: () -> Unit,
    osHalo: Float, onOsHalo: (Float) -> Unit, onOsHaloCommit: () -> Unit,
    osDebris: Float, onOsDebris: (Float) -> Unit, onOsDebrisCommit: () -> Unit,
    osDebrisSize: Float, onOsDebrisSize: (Float) -> Unit, onOsDebrisSizeCommit: () -> Unit,
    osDebrisStrength: Float, onOsDebrisStrength: (Float) -> Unit, onOsDebrisStrengthCommit: () -> Unit,
    osDebrisFiber: Float, onOsDebrisFiber: (Float) -> Unit, onOsDebrisFiberCommit: () -> Unit,
    osDebrisScratch: Float, onOsDebrisScratch: (Float) -> Unit, onOsDebrisScratchCommit: () -> Unit,
    overscanLeakKind: String, onOverscanLeakKind: (String) -> Unit,
    overscanGate: String, onOverscanGate: (String) -> Unit,
    overscanHoles: String, onOverscanHoles: (String) -> Unit,
    overscanCarrier: String, onOverscanCarrier: (String) -> Unit,
    overscanEdgeText: Boolean, onOverscanEdgeText: (Boolean) -> Unit,
    dateBack: DateBackCfg, onDateBack: (DateBackCfg) -> Unit, onDateBackCommit: () -> Unit,
    edgeExtra: EdgeExtraCfg, onEdgeExtra: (EdgeExtraCfg) -> Unit, onEdgeExtraCommit: () -> Unit,
    cropRatioIdx: Int, onCropRatio: (Int) -> Unit,
    rotationDeg: Float, onRotation: (Float) -> Unit, onRotationCommit: () -> Unit,
    quarterTurns: Int, onQuarterTurns: (Int) -> Unit,
    flipH: Boolean, onFlipH: (Boolean) -> Unit,
    flipV: Boolean, onFlipV: (Boolean) -> Unit,
    darkroom: DarkroomCfg, onDarkroom: (DarkroomCfg) -> Unit, onDarkroomCommit: () -> Unit,
    camera: CameraCfg, onCamera: (CameraCfg) -> Unit, onCameraCommit: () -> Unit,
    onReseed: () -> Unit,
    // [r171.9.102] 上游 2.4.1 / iOS 1.4.0 的漏光骰子与「相机自带」
    onShuffleLeak: () -> Unit,
    onRestoreCameraLeak: () -> Unit,
    canRestoreCameraLeak: Boolean,
    // [r19] 「校色 / 原色」的常驻第二入口（胶片页上是一排两档，这里是明细 + 解释）。
    filmTrueColor: Boolean, onFilmTrueColor: (Boolean) -> Unit,
    // 原色模式下这支胶片自带的两支滤片偏移（CC）。滤片读数要把这一份算进去，
    // 否则开着原色读数是 0 CC、画面却是暖的 —— 又一处"读数与画面不符"。
    trueColorCastM: Float, trueColorCastY: Float,
    // 这张照片有没有可印的拍摄数据（EXIF 快门/光圈/模式…）。没有时「DATA 字面」
    // 印出来是一片空白 —— 与其留一个点了没反应的空档，不如当场标成不可用。
    hasShootingData: Boolean,
    /** r169：画布色域。引擎已烘焙 sRGB/P3/ProPhoto/Adobe RGB，这里只做选择。 */
    canvasGamut: String = "sRGB", onCanvasGamut: (String) -> Unit = {},
    /** r169：3FR 机内裁切生效中（此时裁剪比例由相机决定，不是居中比例）。 */
    cameraCropActive: Boolean = false,
    // [r171.9.23] 折叠状态由调用方持有。原来它在这个 composable 里 remember ——
    // 一放大照片，整棵面板树被移出组合，状态跟着没了，回来时「片边」已经合上，
    // 而用户刚才正是在片边里调参数。状态跟着页面走，不跟着树走。
    openSections: Set<Int>, onToggleSection: (Int) -> Unit,
    debrisOpen: Boolean, onDebrisOpen: (Boolean) -> Unit,
    // [r171.9.24] 滚动位置由调用方持有。放大照片时整个页签内容会被移出组合
    // （收起态只留片名/工具/导出），rememberScrollState 跟着树一起没了 ——
    // 面板拉回来时总是停在最顶上，用户刚在「片边」里调的那一段不见了。
    // 滚动位置和折叠状态一样，属于「用户当前在干什么」，必须比组合树活得长。
    scrollState: ScrollState,
    reduceMotion: Boolean,
    /** [第3轮] 出片页形态：只渲染「画幅 + 几何」与「高级调校」入口，顶部加已导出/批量冲洗。 */
    outputOnly: Boolean = false,
    /** [第8轮] 高级调校二级页：直接渲染 8 组真实控件，跳过画幅/入口与只读占位行。 */
    outputAdvanced: Boolean = false,
    onOpenAdvanced: () -> Unit = {},
    onOpenExports: () -> Unit = {},
    onOpenBatch: () -> Unit = {},
    onOpenExportFormat: () -> Unit = {},
) {
    // 折叠状态只是"看哪一组"，与参数无关，不参与配方。
    // 默认只展开「画幅」—— 回到 r94 及以前的样子。r95 试过把「颗粒 · 光晕」也展开，
    // 但那样一进「调校」页就要先滚过整组画幅才看到下面，反而更费事。
    // 可发现性靠的是**改名**（原「影调」与顶部页签「影调」撞名）和折叠头上那个
    // 1.70× 的有效值读数，不靠把页拉长。
    val open = openSections
    fun toggle(i: Int) = onToggleSection(i)

    val applyDate: (DateBackCfg) -> Unit = { c -> onDateBack(c); onDateBackCommit() }

    Column(
        Modifier.fillMaxWidth()
            .verticalScroll(scrollState)
            .padding(vertical = 2.dp)
    ) {
        // [第8轮] 高级调校二级页：直接落进 8 组真实控件
        if (!outputAdvanced) {
        // [第3轮] 出片页顶部入口：已导出胶片 / 批量冲洗；画布色域移进本页折叠区
        if (outputOnly) {
            Row(
                Modifier.fillMaxWidth()
                    .padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 6.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DvChip("已导出胶片", false, onOpenExports, size = 11, action = true)
                DvChip("批量冲洗", false, onOpenBatch, size = 11, action = true)
            }
        }
        // [r171.9.8] 画布色域做成可展开：默认只有一行「画布色域 / 当前值 / 展开箭头」，
        // 与下面的「画幅 / 曝光」各行同构；展开后才出现选择条与说明。
        // 原来它常驻占掉调校页顶部一整行 + 一行说明，把下面的选项往下挤。
        // 文字与界面统一用 Dv.Type.body / Dv.label2，不再单独加字距。
        if (!outputOnly) {
        var gamutOpen by remember { mutableStateOf(false) }
        Row(
            Modifier.fillMaxWidth()
                .padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 4.dp, bottom = 2.dp)
                .clip(RoundedCornerShape(Dv.rBtn))
                .iosTap { gamutOpen = !gamutOpen },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("画布色域", color = Dv.label2, fontSize = Dv.Type.body.sp)
            Spacer(Modifier.weight(1f))
            Text(
                if (canvasGamut == "Adobe RGB (1998)") "Adobe RGB" else canvasGamut,
                color = Dv.label3, fontSize = Dv.Type.micro.sp,
            )
            Spacer(Modifier.width(6.dp))
            ProGlyph(
                ProIcon.Chevron, Dv.label3,
                Modifier.size(12.dp).graphicsLayer { rotationZ = if (gamutOpen) 180f else 0f },
            )
        }
        if (gamutOpen) {
            Row(
                Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DvPickerBar(
                    labels = GamutProof.NAMES.map { if (it == "Adobe RGB (1998)") "Adobe RGB" else it },
                    index = GamutProof.NAMES.indexOf(canvasGamut).coerceAtLeast(0),
                    onSelect = { onCanvasGamut(GamutProof.NAMES[it]) },
                    modifier = Modifier.weight(1f),
                    reduceMotion = reduceMotion,
                )
            }
            Text(
                "画布色域决定冲洗时的工作色彩空间；导出格式单独选择目标色域。",
                color = Dv.label3, fontSize = Dv.Type.micro.sp, lineHeight = 13.sp,
                modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 4.dp),
            )
        }
        } // if (!outputOnly)

        // ================= 0 · 画幅 =================
        Section("画幅", "geometry", 0, 0 in open, ::toggle,
            trailing = { Label(FORMATS.getOrElse(formatIdx) { "" }, color = Dv.label3, size = 10.5f) }) {
            // [r19] 片边开启时这一组其实**不生效**：引擎取的是片门的毫米长度
            // （pipeline.cpp:102 `overscan_wanted() ? gate_long_mm : film_format_mm`），
            // 颗粒尺度、光晕半径全按片门算。
            //
            // [r99] 这里原来是把整组控件**换成一条提示**，高度从约 300dp 收到 46dp。
            // 后果不是"省了一屏"，而是：在「片边」组里点那个开关的瞬间，这一组突然
            // 矮掉 250dp，而 `verticalScroll` 不会跟着锚定 —— 用户眼前的内容整体上移，
            // 他正在看的「片边」滑走，看到的是下面「暗房」的标题。反馈就是"打开片边
            // 会跳到暗房去"。现在控件常驻（片边开着时只是被片门接管，关掉片边就生效），
            // 只在顶上多一条说明，高度几乎不变，视口因此不动。
            if (overscanActive) {
                // [第 9 轮 P0-4] 平底提示条：透明透出机身 + 1dp track 4dp 细框，不铺 panelTop 平色
                Row(Modifier.fillMaxWidth()
                    .border(1.dp, Dv.track.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(4.dp).clip(CircleShape).background(Dv.accentText))
                    Spacer(Modifier.width(8.dp))
                    Text("片边已开启：画框与画幅由片边控制，下方裁剪与拉直暂不生效；关闭片边后恢复。",
                        color = Dv.label2, fontSize = 11.sp, lineHeight = 14.sp)
                }
                Spacer(Modifier.height(8.dp))
            }
            ChipScroller(FORMATS.map { it to it }, formatIdx, onFormat)
            Spacer(Modifier.height(6.dp))
            ParamRow("裁剪比例", if (cameraCropActive) "机内裁切" else CROP_RATIOS.getOrNull(cropRatioIdx)?.first ?: "原始")
            if (cameraCropActive) {
                Text("相机写入的裁切已应用；点下方任一比例可改回手动裁剪。",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 13.sp,
                    modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 2.dp))
            }
            ChipScroller(CROP_RATIOS.mapIndexed { i, p -> i to p.first }, cropRatioIdx, onCropRatio)
            Spacer(Modifier.height(8.dp))
            ParamBlock("拉直", "%+.1f°".format(rotationDeg), note = "±15°") {
                TickerSlider(
                    value = rotationDeg, onValueChange = onRotation, onValueChangeFinished = onRotationCommit,
                    valueRange = -15f..15f, snapStep = 0.5f, majorStep = 5f, reduceMotion = reduceMotion,
                    default = 0f)
            }
            ParamRow("转向", "${quarterTurns * 90}°")
            ChipScroller(
                listOf(0 to "0°", 1 to "90°", 2 to "180°", 3 to "270°"),
                quarterTurns, onQuarterTurns)
            Spacer(Modifier.height(6.dp))
            SwitchRow("水平翻转", flipH, onFlipH)
            SwitchRow("垂直翻转", flipV, onFlipV)
            // [第3轮] 出片页把「画布色域」收进本页折叠区
            if (outputOnly) {
                Spacer(Modifier.height(6.dp))
                ParamRow("画布色域",
                    if (canvasGamut == "Adobe RGB (1998)") "Adobe RGB" else canvasGamut)
                DvPickerBar(
                    labels = GamutProof.NAMES.map { if (it == "Adobe RGB (1998)") "Adobe RGB" else it },
                    index = GamutProof.NAMES.indexOf(canvasGamut).coerceAtLeast(0),
                    onSelect = { onCanvasGamut(GamutProof.NAMES[it]) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter),
                    reduceMotion = reduceMotion,
                )
            }
        }

        if (outputOnly) {
            Row(
                Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter,
                    top = 6.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("输出格式", color = Dv.label2, fontSize = Dv.Type.body.sp)
                Spacer(Modifier.weight(1f))
                Text("JPEG / PNG / TIFF · 导出时选", color = Dv.label3, fontSize = Dv.Type.micro.sp)
                Spacer(Modifier.width(6.dp))
                DvChip("选择", false, onOpenExportFormat, size = 11, action = true)
            }
        } // if (outputOnly)
        } // !outputAdvanced

        // ================= 1 · 颗粒 · 光晕 =================
        // 原来这块叫「影调」，与顶部页签「影调」撞名（那边是 Layer 2 的色温/曝光）。
        // 改名之后，折叠头上那个 %.2f× 才是能被读懂的读数：它就是颗粒的有效值。
        Section("颗粒 · 光晕", "grain", 1, 1 in open, ::toggle,
        displayIndex = if (outputAdvanced) 1 else 1,
            trailing = { Label("%.2f×".format(minOf(grain * grainOwn, StockGrain.MAX)), color = Dv.label3, size = 10.5f) }) {
            SwitchRow("移除防光晕层", antihalationRemoved, onAntihalation)
            // 1× 是"这支胶片本来的颗粒"，大于 1 才是加浓。有效值夹在 2.0（引擎上限）。
            // [r95] 高系数胶片（Tri-X 1.70）滑杆过 1.17 就被夹住 —— 那不是坏了，
            // 是到头了。这一行必须写出来，否则"后半段拖不动"会被当成 bug。
            val grainEff = minOf(grain * grainOwn, StockGrain.MAX)
            ParamBlock("颗粒", "%.2f×".format(grainEff),
                note = if (grainEff >= StockGrain.MAX - 0.005f) {
                    "滑杆 %.2f · 该片 %.2f · 已到上限".format(grain, grainOwn)
                } else {
                    "滑杆 %.2f · 该片 %.2f".format(grain, grainOwn)
                }) {
                TickerSlider(value = grain, onValueChange = onGrainChange, onValueChangeFinished = onGrainCommit,
                    valueRange = 0f..2f, snapStep = 0.1f, majorStep = 0.5f, reduceMotion = reduceMotion,
                    default = 1f)
            }
            // [r171.9.21] 颗粒的另外两个轴（FrameMatter）。强度是"画多少"，
            // 大小是"每一颗多大"，柔和度是"每一颗的边缘糊到什么程度"。
            // 两个都是倍率：1× = 这支胶片原本的颗粒结构，所以默认值下出片不变。
            ParamBlock("颗粒大小", "%.2f×".format(grainSize), note = "particle area") {
                TickerSlider(value = grainSize, onValueChange = onGrainSizeChange,
                    onValueChangeFinished = onGrainSizeCommit, valueRange = 0.4f..3f, snapStep = 0.05f,
                    majorStep = 0.5f, reduceMotion = reduceMotion, default = 1f)
            }
            ParamBlock("颗粒柔和度", "%.2f×".format(grainSoft), note = "grain blur") {
                TickerSlider(value = grainSoft, onValueChange = onGrainSoftChange,
                    onValueChangeFinished = onGrainSoftCommit, valueRange = 0f..3f, snapStep = 0.05f,
                    majorStep = 0.5f, reduceMotion = reduceMotion, default = 1f)
            }
            ParamBlock("光晕", "%.2f×".format(halation), note = "0–4") {
                TickerSlider(value = halation, onValueChange = onHalationChange, onValueChangeFinished = onHalationCommit,
                    valueRange = 0f..4f, snapStep = 0.2f, majorStep = 1f, reduceMotion = reduceMotion,
                    default = 1f)
            }
        }

        // ================= 2 · 片边 =================
        Section("片边", "overscan", 2, 2 in open, ::toggle,
        displayIndex = if (outputAdvanced) 2 else 2,
            trailing = { DvToggle(overscanActive, onOverscanActive, desc = "片边") }) {
            if (!overscanActive) {
                Text("开启后按所选片幅重排画面：片门、齿孔、片基上的厂商边码都会出现",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 4.dp, bottom = 4.dp))
            } else {
                // [r112] 片幅清单只有一份（OverscanFrame.osFormatList），标签也由 id 导出。
                // 以前这里另写 17 项标签、取景台用 12 项 id，两边靠 osFormatKey 来回翻；
                // 加一种片幅要改三处，漏一处就"能选但认不出"。
                val osFormats = osFormatList()
                ParamRow("片幅", osFormatLabel(overscanFormat))
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    osFormats.forEach { f ->
                        DvChip(osFormatLabel(f), overscanFormat == f, { onOverscanFormat(f) }, size = 11)
                    }
                }
                // 取景：门幅决定形状，位置和放大由用户定。以前只能居中裁，
                // 想让人靠左一点、地平线压低一点都没有入口
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    DvMiniButton("调整取景") { onOpenFrame() }
                    Spacer(Modifier.width(9.dp))
                    Text(
                        "拖动画面 · 双指缩放 · 片门不动",
                        color = Dv.label3, fontSize = 11.sp
                    )
                }
                Spacer(Modifier.height(8.dp))
                ParamBlock("片边雾", "%.1f".format(overscanFog), note = "edge fog") {
                    TickerSlider(value = overscanFog, onValueChange = onOverscanFog,
                        onValueChangeFinished = onOverscanFogCommit, valueRange = 0f..4f, snapStep = 0.1f,
                        majorStep = 1f, reduceMotion = reduceMotion, default = 1f)
                }
                ParamBlock("漏光", "%.1f".format(overscanLeaks), note = "light leak") {
                    TickerSlider(value = overscanLeaks, onValueChange = onOverscanLeaks,
                        onValueChangeFinished = onOverscanLeaksCommit, valueRange = 0f..4f, snapStep = 0.1f,
                        majorStep = 1f, reduceMotion = reduceMotion, default = 0f)
                }
                // [r171.9.21] 漏光分两组：贴着齿孔那道细亮边（扫描仪看到的孔壁），
                // 与整条片的薄雾。前者 1× 就是实测的样子，后者默认关。
                ParamBlock("齿孔亮边", "%.2f×".format(osPerfGlow), note = "hole rim") {
                    TickerSlider(value = osPerfGlow, onValueChange = onOsPerfGlow,
                        onValueChangeFinished = onOsPerfGlowCommit, valueRange = 0f..3f, snapStep = 0.05f,
                        majorStep = 0.5f, reduceMotion = reduceMotion, default = 1f)
                }
                ParamBlock("亮边扩散", "%.2f×".format(osPerfSpread), note = "rim falloff") {
                    TickerSlider(value = osPerfSpread, onValueChange = onOsPerfSpread,
                        onValueChangeFinished = onOsPerfSpreadCommit, valueRange = 0.2f..3f, snapStep = 0.05f,
                        majorStep = 0.5f, reduceMotion = reduceMotion, default = 1f)
                }
                ParamBlock("全片柔晕", "%.2f".format(osHalo), note = "strip halo") {
                    TickerSlider(value = osHalo, onValueChange = onOsHalo,
                        onValueChangeFinished = onOsHaloCommit, valueRange = 0f..3f, snapStep = 0.05f,
                        majorStep = 0.5f, reduceMotion = reduceMotion, default = 0f)
                }
                // [r171.9.22] 磨损：一片在相机里走过、在灯箱上放过、在扫描仪上
                // 滚过的片基。尘、纤维、划痕都是**片基上**的东西，不在底片影像里，
                // 所以它们画在成品上（与边码同一层），不是"胶片颗粒"的一部分。
                // 数量为 0 时引擎一行都不画，老配方因此不变。
                DebrisBlock(
                    debris = osDebris, onDebris = onOsDebris, onDebrisCommit = onOsDebrisCommit,
                    size = osDebrisSize, onSize = onOsDebrisSize, onSizeCommit = onOsDebrisSizeCommit,
                    strength = osDebrisStrength, onStrength = onOsDebrisStrength,
                    onStrengthCommit = onOsDebrisStrengthCommit,
                    fiber = osDebrisFiber, onFiber = onOsDebrisFiber, onFiberCommit = onOsDebrisFiberCommit,
                    scratch = osDebrisScratch, onScratch = onOsDebrisScratch,
                    onScratchCommit = onOsDebrisScratchCommit,
                    open = debrisOpen, onOpen = onDebrisOpen,
                    reduceMotion = reduceMotion,
                )
                // [r98] 漏光的形态。三种都是"从片边漏进来的光"，只是它进来的
                // 方式不同：片盒开口是贴边的一条长光带（band），后盖没关严是整条边
                // 大范围泛白（wash），快门帘的针孔是一串小圆斑（spot）。
                // 引擎侧只换 σs/σt 的取法，位置与亮度仍由同一组种子决定。
                EnumRow("漏光形态", listOf("auto", "band", "wash", "spot"),
                    overscanLeakKind, onOverscanLeakKind,
                    display = {
                        when (it) {
                            "auto" -> "随机"
                            "band" -> "光带"
                            "wash" -> "泛白"
                            "spot" -> "斑点"
                            else -> it
                        }
                    })
                // [r171.9.102] Shuffle：每按一次给漏光新位置与形态；「相机自带」回到掷骰子前。
                Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("漏光骰子", color = Dv.label2, fontSize = Dv.Type.body.sp)
                        Text("换一个漏光位置与形态，不动片边", color = Dv.label3, fontSize = 11.sp)
                    }
                    DvChip("掷骰子", false, onShuffleLeak, size = 11, action = true)
                    Spacer(Modifier.width(6.dp))
                    if (canRestoreCameraLeak) {
                        DvChip("相机自带", false, onRestoreCameraLeak, size = 11, action = true)
                    } else {
                        Text("相机自带", color = Dv.label3, fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 12.dp))
                    }
                }
                EnumRow("片门", listOf("auto", "square", "rounded", "eared", "shouldered", "kicked"),
                    overscanGate, onOverscanGate)
                EnumRow("齿孔", listOf("white", "black"), overscanHoles, onOverscanHoles)
                EnumRow("载体", listOf("none", "black", "open"), overscanCarrier, onOverscanCarrier)
                Spacer(Modifier.height(4.dp))
                SwitchRow("边码文字", overscanEdgeText, onOverscanEdgeText, note = "厂商印在片基上的型号与帧号")
                // [r15] 这一项原来叫「光圈」并显示成 f/2.8，让人以为片边上会印出光圈数字。
                // 查引擎：overscan.cpp 里 f_number 只参与 `penumbra = gate_gap / (2N)`，
                // 也就是片门边缘阴影的宽度（params.hpp 注释写的是 "EXIF; sets the gate penumbra"），
                // 边缘上并不会多出任何字形。这里把真实作用、以及它有多小，直接写在控件旁边。
                val fnEff = if (edgeExtra.fNumber <= 0f) 5.6f else edgeExtra.fNumber
                val penUm = 0.29f / (2f * fnEff) * 1000f       // 片门缝隙 0.18–0.40 mm，取中值 0.29
                ParamRow(
                    "片门光圈",
                    if (edgeExtra.fNumber <= 0f) "自动 f/5.6"
                    else "f/${if (edgeExtra.fNumber % 1f == 0f) edgeExtra.fNumber.toInt().toString() else edgeExtra.fNumber}",
                    note = "半影 ${"%.0f".format(penUm)} μm",
                )
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    F_STOPS.forEach { f ->
                        DvChip(
                            if (f == 0f) "自动" else "f/${if (f % 1f == 0f) f.toInt().toString() else f}",
                            kotlin.math.abs(edgeExtra.fNumber - f) < 0.05f,
                            { onEdgeExtra(edgeExtra.copy(fNumber = f)); onEdgeExtraCommit() }, size = 11)
                    }
                }
                Text("控制片门边缘柔和度，光圈越大越锐利；细节需全尺寸导出才可见。",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 13.sp,
                    modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 4.dp, bottom = 2.dp))
                Spacer(Modifier.height(8.dp))
                ParamBlock("起始帧号", if (edgeExtra.frameNumber <= 0) "随机" else "${edgeExtra.frameNumber}",
                    note = "0 = 由种子决定") {
                    TickerSlider(
                        value = edgeExtra.frameNumber.toFloat(),
                        onValueChange = { onEdgeExtra(edgeExtra.copy(frameNumber = it.toInt())) },
                        onValueChangeFinished = onEdgeExtraCommit,
                        valueRange = 0f..40f, snapStep = 1f, majorStep = 5f, reduceMotion = reduceMotion,
                        default = 0f)
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("随机片边", color = Dv.label2, fontSize = 13.sp)
                        Text("换一卷新片基：两套引擎的片边纹理、帧号与漏光一起重排", color = Dv.label3, fontSize = 11.sp)
                    }
                    Box(Modifier.clip(RoundedCornerShape(Dv.rChip))
                        .background(Dv.accentSoft)
                        .iosTap(pressScale = 0.95f, pressDim = 0.8f, haptic = true) { onReseed() }
                        .padding(horizontal = 14.dp, vertical = 7.dp)) {
                        Text("重掷", color = Dv.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }


        // ================= 3 · 叠片 =================
        Section("叠片", "composite", 3, 3 in open, ::toggle,
        displayIndex = if (outputAdvanced) 3 else 3,
            trailing = { if (pairActive) Label("半格组", color = Orange, size = 10.5f) }) {
            Text(
                "两张画面放进同一格底片：双曝是两次曝光的光相加，半格组是同一格里并排两格 18×24",
                color = Dv.label3, fontSize = 11.sp, lineHeight = 14.sp,
                modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 6.dp)
            )
            CompositeRow("双重曝光", "第二张的光叠在现在这张上", "选择第二张", compositeBusy, onDoubleExposure)
            CompositeRow("半格组", "左右两格，共用这支胶片与相纸", if (pairActive) "重选第二张" else "选择第二张",
                compositeBusy, onHalfFramePair)
            if (pairActive) {
                Row(Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("半格组开启中 · 片幅已锁 135 半格", color = Dv.accent, fontSize = 11.sp,
                        modifier = Modifier.weight(1f))
                    Text("退出", color = Dv.label2, fontSize = 11.sp,
                        modifier = Modifier.clip(androidx.compose.foundation.shape.CircleShape)
                            .iosTap(pressDim = 0.6f, haptic = true) { onPairOff() }
                            .padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
            if (canUndoComposite) {
                Row(Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("想回到叠片之前那张？", color = Dv.label3, fontSize = 11.sp,
                        modifier = Modifier.weight(1f))
                    Text("撤销叠片", color = Dv.label2, fontSize = 11.sp,
                        modifier = Modifier.clip(androidx.compose.foundation.shape.CircleShape)
                            .iosTap(pressDim = 0.6f, haptic = true) { onUndoComposite() }
                            .padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
        }


        // ================= 3 · 日期后背 =================
        Section("日期后背", "date back", 4, 4 in open, ::toggle,
        displayIndex = if (outputAdvanced) 4 else 4,
            trailing = { DvToggle(dateBack.active, { applyDate(dateBack.copy(active = it)) }, desc = "日期后背") }) {
            if (!dateBack.active) {
                Text("相机在底片上烧的日期。可印在画面角落，也可印在齿孔之间（需片边）",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 4.dp, bottom = 4.dp))
            } else {
                // [r19] 「DATA」面印的是**这张照片自己的**快门/光圈/模式/焦距（来自 EXIF）。
                // 截图、导出的 PNG、没有 EXIF 的图 —— 这一档以前看着可选、点了却印出一片空白。
                // 现在没有数据就把它标暗并说明，而不是留个空档。
                // [r171.9.21] 多了一档 `dseg`：直角、粗段的数码管（石英后背那种）。
                // 原来的 lcd 是斜体细段，两种并排放着才看得出区别。
                EnumRow("字面", listOf("lcd", "dseg", "dots", "data"), dateBack.style,
                    { applyDate(dateBack.copy(style = it)) },
                    disabled = if (hasShootingData) emptySet() else setOf("data")) {
                    when (it) {
                        "lcd" -> "LCD"
                        "dseg" -> "数码管"
                        "dots" -> "点阵"
                        else -> "DATA"
                    }
                }
                // 日期/时间格式。引擎只画字形，排版全在宿主，所以这一排换的是
                // `date_imprint_text` 的内容，不是引擎参数。
                if (dateBack.style != "data") {
                    EnumRow("格式", DATE_BACK_FORMATS, dateBack.fmt,
                        { applyDate(dateBack.copy(fmt = it)) }) { dateBackFormatLabel(it) }
                }
                if (!hasShootingData) {
                    Text("这张照片没有拍摄数据（EXIF），所以「DATA」面印不出内容 —— 已置灰",
                        color = Dv.label3, fontSize = 11.sp, lineHeight = 13.sp,
                        modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 2.dp))
                }
                // 「齿孔间」是把字印在片基/齿孔之间，只有开了片边才有那块位置。
                // 没开片边时引擎直接跳过整个日期节点（那就等于开关失效），所以置灰并说清。
                EnumRow("位置", listOf("frame", "rebate"), dateBack.placement,
                    { applyDate(dateBack.copy(placement = it)) },
                    disabled = if (overscanActive) emptySet() else setOf("rebate")) {
                    if (it == "frame") "画面内" else "齿孔间"
                }
                if (!overscanActive && dateBack.placement == "frame") {
                    Text("「齿孔间」需要片边提供位置；开启「片边」后才能选",
                        color = Dv.label3, fontSize = 11.sp, lineHeight = 13.sp,
                        modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 2.dp))
                } else if (!overscanActive && dateBack.placement == "rebate") {
                    Text("现在是「齿孔间」但片边没开 —— 这行字不会印出来，请开启片边或切回「画面内」",
                        color = Dv.red.copy(alpha = 0.85f), fontSize = 11.sp, lineHeight = 13.sp,
                        modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 2.dp))
                }
                EnumRow("角落", listOf("br", "bl", "tr", "tl"), dateBack.corner,
                    { applyDate(dateBack.copy(corner = it)) }) {
                    when (it) { "br" -> "右下"; "bl" -> "左下"; "tr" -> "右上"; else -> "左上" }
                }
                ParamBlock("字号", "%.2f×".format(dateBack.size)) {
                    TickerSlider(value = dateBack.size, onValueChange = { onDateBack(dateBack.copy(size = it)) },
                        onValueChangeFinished = onDateBackCommit, valueRange = 0.4f..3f, snapStep = 0.1f,
                        majorStep = 1f, reduceMotion = reduceMotion, default = 1f)
                }
                ParamBlock("浓度", "%+.1f EV".format(dateBack.ev)) {
                    TickerSlider(value = dateBack.ev, onValueChange = { onDateBack(dateBack.copy(ev = it)) },
                        onValueChangeFinished = onDateBackCommit, valueRange = -2f..8f, snapStep = 0.5f,
                        majorStep = 2f, reduceMotion = reduceMotion, default = 3.5f)
                }
                // [r171.9.21] 字间距。只对七段/数码管有效（点阵的格子间距是字形自带的），
                // 点阵面下拖它不会改变出片 —— 引擎在 dots 分支里不读 tracking。
                // 1× = 该字面原本的间距，老配方套回来一字不差。
                ParamBlock("字间距", "%.2f×".format(dateBack.tracking)) {
                    TickerSlider(value = dateBack.tracking,
                        onValueChange = { onDateBack(dateBack.copy(tracking = it)) },
                        onValueChangeFinished = onDateBackCommit, valueRange = 0f..3f, snapStep = 0.05f,
                        majorStep = 1f, reduceMotion = reduceMotion, default = 1f)
                }
                if (dateBack.placement == "frame") {
                    ParamBlock("距边·横", "%.1f mm".format(edgeExtra.insetX)) {
                        TickerSlider(value = edgeExtra.insetX,
                            onValueChange = { onEdgeExtra(edgeExtra.copy(insetX = it)) },
                            onValueChangeFinished = onEdgeExtraCommit, valueRange = 0f..15f, snapStep = 0.1f,
                            majorStep = 1f, reduceMotion = reduceMotion, default = 3f)
                    }
                    ParamBlock("距边·纵", "%.1f mm".format(edgeExtra.insetY)) {
                        TickerSlider(value = edgeExtra.insetY,
                            onValueChange = { onEdgeExtra(edgeExtra.copy(insetY = it)) },
                            onValueChangeFinished = onEdgeExtraCommit, valueRange = 0f..15f, snapStep = 0.1f,
                            majorStep = 1f, reduceMotion = reduceMotion, default = 2.4f)
                    }
                }
            }
        }

        // ================= 4 · 暗房 =================
        // 引擎的 print_exposure 是「少曝光更亮」，这里换算成摄影习惯的「档」，往右更亮。
        val brightStops = (-Math.log(darkroom.exposure.toDouble()) / Math.log(2.0)).toFloat()
        Section("暗房", "enlarger", 5, 5 in open, ::toggle,
        displayIndex = if (outputAdvanced) 5 else 5,
            trailing = { Label("%+.1f 档".format(brightStops), color = Dv.label3, size = 10.5f) }) {
            Text("同一张底片换相纸、拨滤色片 —— 真实暗房里颜色就是这样变的",
                color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 4.dp))
            // [r19] 「校色 / 原色」的常驻说明位。胶片页上那一排只是两个词，这里
            // 负责回答"它到底在做什么"：彩扩机会按每支胶片各自的中性滤片把它配平到
            // 同一个中性点（所以 26 支印出来几乎一样）；关掉配平、共用一套滤片，
            // 每支片自身的色偏才重新显现。这就是同一台放大机、同一盒滤片的真实做法。
            SwitchRow(
                "保留各片本色", filmTrueColor, onFilmTrueColor,
                note = "关：各片按自己的滤片配平（彩扩机做法，互相接近）· 开：共用一套滤片，色偏各自显现",
            )
            Spacer(Modifier.height(4.dp))
            ParamBlock("亮度", "%+.1f 档".format(brightStops)) {
                TickerSlider(value = brightStops.coerceIn(-2f, 2f),
                    onValueChange = { onDarkroom(darkroom.copy(exposure = Math.pow(2.0, -it.toDouble()).toFloat())) },
                    onValueChangeFinished = onDarkroomCommit, valueRange = -2f..2f, snapStep = 0.1f,
                    majorStep = 1f, reduceMotion = reduceMotion, default = 0f)
            }
            // [r18] 读数换成 CC：一个 shift 单位 = 60 CC（MainActivity.FILTER_CC_SCALE）。
            // 以前显示原始 shift，而引擎默认 1 CC/单位 —— 滑杆推到头只有 1 CC，画面上
            // 什么都不会变，等于一根没接线的滑杆。
            ParamBlock("黄滤片", "%+.0f CC".format(darkroom.yShift * 60f + trueColorCastY),
                note = if (trueColorCastY != 0f) "含原色 %+.0f".format(trueColorCastY) else "→ 更蓝") {
                TickerSlider(value = darkroom.yShift, onValueChange = { onDarkroom(darkroom.copy(yShift = it)) },
                    onValueChangeFinished = onDarkroomCommit, valueRange = -1f..1f, snapStep = 0.05f,
                    majorStep = 0.5f, reduceMotion = reduceMotion, default = 0f)
            }
            ParamBlock("品红滤片", "%+.0f CC".format(darkroom.mShift * 60f + trueColorCastM),
                note = if (trueColorCastM != 0f) "含原色 %+.0f".format(trueColorCastM) else "→ 更绿") {
                TickerSlider(value = darkroom.mShift, onValueChange = { onDarkroom(darkroom.copy(mShift = it)) },
                    onValueChangeFinished = onDarkroomCommit, valueRange = -1f..1f, snapStep = 0.05f,
                    majorStep = 0.5f, reduceMotion = reduceMotion, default = 0f)
            }
            // 有用区间只有 0…0.03，显示成 ×100（0…3），否则滑杆前 3% 就走完了全部范围
            ParamBlock("预闪", "%.2f".format(darkroom.preflash * 100f)) {
                TickerSlider(value = (darkroom.preflash * 100f).coerceIn(0f, 3f),
                    onValueChange = { onDarkroom(darkroom.copy(preflash = it / 100f)) },
                    onValueChangeFinished = onDarkroomCommit, valueRange = 0f..3f, snapStep = 0.1f,
                    majorStep = 1f, reduceMotion = reduceMotion, default = 0f)
            }

            // ===== [r33] 对比度蒙版（RFC-024）=====
            //
            // 这是暗房里**遮挡与加光**的自动化版本：引擎按画面结构分区改变印相曝光，
            // 高光侧多曝、阴影侧少曝。改的是印相曝光而不是像素，所以拉高光不会连带
            // 把云压平 —— 这是像素曲线做不到的，也是它值得从 Layer 2 里分出来的原因。
            //
            // 全部参数都在 PRINT 层：只重印相纸、不重冲负片。但蒙版分析本身要跑一次
            // 高斯（上游实测 45MP 上 260–600ms，手机上只会更久），所以 scale 这类
            // 改动只在**松手之后**才出图 —— 拖动时画面不动是预期行为，不是卡死。
            Spacer(Modifier.height(10.dp))
            Hairline(alpha = 0.06f)
            Spacer(Modifier.height(4.dp))
            // [r34] 打开开关时如果两个档数都是 0，先把高光侧放到 1.5 档。
            //
            // 引擎的取法是 `contrast_mask_wanted() = active && (highlights>0 || shadows>0)`，
            // 也就是说开关本身**不改画面** —— 0 档就是原样。与其让用户先怀疑功能
            // 是坏的，不如让开灯就有画面。
            //
            // [r35] 这个 2 档现在真的看得见：这张相纸的中灰到纸白只有 1.8 档、到纸黑
            // 只有 1.9 档，而旧标定要"膝点外 4 档"才达到满值（等于纸白再往外两档，
            // 那儿的密度早就压平了），所以 1.5 档在纸白位只挪了 0.03 档 ≈ 0.002 密度，
            // 等于没动。标定改成"膝点外 1 档"后，同一个 1.5 档在纸白是 +0.96 档
            // （密度 0.05 → 0.28），2 档在天空这一类中高亮区也到了 +0.9 档，
            // 是肉眼明确的"压住高光"。
            SwitchRow(
                "分区印相", darkroom.cmActive,
                { on ->
                    val seed = on && darkroom.cmHighlights == 0f && darkroom.cmShadows == 0f
                    onDarkroom(darkroom.copy(cmActive = on,
                        cmHighlights = if (seed) 2.0f else darkroom.cmHighlights))
                    onDarkroomCommit()
                },
                note = "暗房遮挡与加光 · 改印相曝光，不改像素",
            )
            if (darkroom.cmActive) {
                Text("开关只是许可：0 档即原样。打开时会先把高光侧置 2 档，可直接归零",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 13.sp,
                    modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 2.dp))
                ParamBlock("高光侧", "%.1f 档".format(darkroom.cmHighlights), note = "多曝 · 压住高光") {
                    TickerSlider(value = darkroom.cmHighlights,
                        onValueChange = { onDarkroom(darkroom.copy(cmHighlights = it)) },
                        onValueChangeFinished = onDarkroomCommit, valueRange = 0f..3f, snapStep = 0.1f,
                        majorStep = 1f, reduceMotion = reduceMotion, default = 0f)
                }
                ParamBlock("阴影侧", "%.1f 档".format(darkroom.cmShadows), note = "少曝 · 提亮暗部") {
                    TickerSlider(value = darkroom.cmShadows,
                        onValueChange = { onDarkroom(darkroom.copy(cmShadows = it)) },
                        onValueChangeFinished = onDarkroomCommit, valueRange = 0f..3f, snapStep = 0.1f,
                        majorStep = 1f, reduceMotion = reduceMotion, default = 0f)
                }
                ParamBlock("中间调保护", "%.1f 档".format(darkroom.cmCore), note = "0–3 · 越大越不碰中灰") {
                    TickerSlider(value = darkroom.cmCore,
                        onValueChange = { onDarkroom(darkroom.copy(cmCore = it)) },
                        onValueChangeFinished = onDarkroomCommit, valueRange = 0f..3f, snapStep = 0.1f,
                        majorStep = 1f, reduceMotion = reduceMotion, default = 1f)
                }
                ParamBlock("蒙版尺度", "%.3f".format(darkroom.cmScale), note = "0.002–0.12 · 长边比例") {
                    TickerSlider(value = darkroom.cmScale.coerceIn(0.002f, 0.12f),
                        onValueChange = { onDarkroom(darkroom.copy(cmScale = it)) },
                        onValueChangeFinished = onDarkroomCommit, valueRange = 0.002f..0.12f,
                        snapStep = 0.002f, majorStep = 0.02f, reduceMotion = reduceMotion, default = 0.03f)
                }
                Text("尺度越大分区越粗；松手后重算蒙版并出图。",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 13.sp,
                    modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 2.dp))
            }
        }
        // ================= 6 · 解码曲线 =================
        Section("解码曲线", "decode", 6, 6 in open, ::toggle,
        displayIndex = if (outputAdvanced) 6 else 6,
            trailing = {
                if (!sceneCurve.isIdentity) {
                    Label(if (sceneApplied) "已应用" else "待应用",
                        color = if (sceneApplied) Dv.accent else Orange, size = 10.5f)
                }
            }) {
            Text(
                "调整进入胶片前的动态范围，松手后自动按原片重算。",
                color = Dv.label3, fontSize = 11.sp, lineHeight = 14.sp,
                modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 2.dp)
            )
            // [r49.3] 「拖了没反应」的另一半原因：主图默认开着自动曝光，它会把整体
            // 亮度重新配平到中灰。于是「场景曝光」表现为胶片吃到的光量变了（高光余量、
            // 颗粒、光晕跟着变），画面中灰却还是那个中灰 —— 看着就像滑杆没用。
            // 这一句必须写在这里，否则用户永远以为是功能坏了。
            if (!sceneSupported) {
                // RAW 走引擎 LibRaw 解码，像素从头到尾没进过 Java 堆，这条曲线在
                // 宿主侧无从下手。以前这里照样给三个能拖的滑杆，拖完点「应用」也只是
                // 把整张图重新导入一遍 —— 用户看到的就是「解码曲线完全没有效果」。
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Dv.rTile))
                    .background(Orange.copy(alpha = 0.08f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("当前 RAW 照片不支持解码曲线，请导入 JPEG / PNG 后使用。",
                        color = Dv.orangeLight, fontSize = 11.sp, lineHeight = 14.sp)
                }
            } else {
            Text(
                "自动曝光会平衡整体亮度；场景曝光改变进光量，阴影/高光调整影调形状。",
                color = Dv.label3, fontSize = 11.sp, lineHeight = 13.sp,
                modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 4.dp)
            )
            ParamBlock("场景曝光", "%+.1f EV".format(sceneCurve.ev), note = "−3…+3") {
                TickerSlider(
                    value = sceneCurve.ev,
                    onValueChange = { onSceneCurve(sceneCurve.copy(ev = it)) },
                    onValueChangeFinished = onSceneCommit,
                    valueRange = -3f..3f, snapStep = 0.1f, majorStep = 1f,
                    reduceMotion = reduceMotion, default = 0f)
            }
            ParamBlock("阴影", "%.2f".format(sceneCurve.shadow), note = "0–1") {
                TickerSlider(
                    value = sceneCurve.shadow,
                    onValueChange = { onSceneCurve(sceneCurve.copy(shadow = it)) },
                    onValueChangeFinished = onSceneCommit,
                    valueRange = 0f..1f, snapStep = 0.05f, majorStep = 0.5f,
                    reduceMotion = reduceMotion, default = 0f)
            }
            ParamBlock("高光", "%.2f".format(sceneCurve.highlight), note = "0–1") {
                TickerSlider(
                    value = sceneCurve.highlight,
                    onValueChange = { onSceneCurve(sceneCurve.copy(highlight = it)) },
                    onValueChangeFinished = onSceneCommit,
                    valueRange = 0f..1f, snapStep = 0.05f, majorStep = 0.5f,
                    reduceMotion = reduceMotion, default = 0f)
            }
            Row(Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        sceneCurve.isIdentity -> "与原片一致"
                        sceneApplied -> "已按此曲线重算"
                        else -> "松手即生效；若没变，点右侧重算"
                    },
                    color = if (sceneApplied) Dv.label3 else Orange, fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
                // 松手已经自动重算，这个按钮是"手动再跑一遍"的兜底（例如上次重算失败）
                DvMiniButton("重算") { onApplySceneCurve() }
            }
            }   // sceneSupported
        }


        // ================= 5 · 胶片细节 =================
        Section("胶片细节", "couplers", 7, 7 in open, ::toggle,
        displayIndex = if (outputAdvanced) 7 else 7,
            trailing = { Label("%.2f×".format(darkroom.glare), color = Dv.label3, size = 10.5f) }) {
            // ===== [r38] 负片反差（density_curve_gamma）=====
            //
            // 唯一一项"引擎支持、界面没有"的功能。它和下面几项不是一回事：
            // dir_couplers / glare / scatter 都在**印相 / 扫描**侧，这一项动的是负片
            // 自己的密度曲线 —— 把曲线的横轴（log 曝光）按 1/gamma 缩放，形状不变、
            // 横轴被拉伸，于是局部斜率整体除以 gamma：
            //   gamma 越大越平（灰、宽容度大）；越小越硬（反差大，容易黑死白死）。
            // 引擎范围 0.2…4（params.cpp:59），1.0 = 这支胶片本来的样子。
            // 属 SHOOT 层：改一次要重冲负片，所以拖动只改读数，松手才渲。
            ParamBlock("负片反差", "%.2f×".format(densityGamma), note = "0.2–4 · 1 = 原样，越大越平") {
                TickerSlider(value = densityGamma.coerceIn(0.2f, 4f),
                    onValueChange = onDensityGamma, onValueChangeFinished = onDensityGammaCommit,
                    valueRange = 0.2f..4f, snapStep = 0.05f, majorStep = 1f,
                    reduceMotion = reduceMotion, default = 1f)
            }
            Text("调整负片密度曲线：值越小反差越强，松手后重新冲洗并出图。",
                color = Dv.label3, fontSize = 11.sp, lineHeight = 13.sp,
                modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 2.dp, bottom = 8.dp))
            // [r25] 量程从 0…3 放到 0…10。
            //
            // 引擎里 glare 的真实量是「叠加光占白点的比例」：percent = 0.03 × amount，
            // 再在 spk_glare_add 里除以 100（params.hpp:150 与 util.metal:47）。
            // 也就是说 amount=1 只有 0.03% 的光 —— 8bit 上不到 1/255，几乎看不见；
            // 原来的 0…3 一直待在这个"看不见"的区间里，滑杆推到头也像没接线。
            // 上游自己的标定扫描（glare_ramp）用的是 0.02%…0.4%，对应 amount 0.7…13，
            // 所以 0…10 才是这个参数真正有意义的行程：1 = 相纸原样，10 = 肉眼可辨的雾。
            ParamBlock("相纸光泽", "%.1f×".format(darkroom.glare), note = "0–10 · 1 = 原样") {
                TickerSlider(value = darkroom.glare, onValueChange = { onDarkroom(darkroom.copy(glare = it)) },
                    onValueChangeFinished = onDarkroomCommit, valueRange = 0f..10f, snapStep = 0.1f,
                    majorStep = 2f, reduceMotion = reduceMotion, default = 1f)
            }
            // 互层抑制：关掉（0）时颜色分离度上升、反差变硬；加满（4）时更闷。
            // 它是真的在算 —— 乘在整个 couplers 抑制矩阵上（curves.cpp:125），
            // 再经 density_curves_before_dir_couplers 改写密度曲线。
            ParamBlock("定向成色耦合", "%.2f×".format(darkroom.dirCouplers), note = "dir couplers") {
                TickerSlider(value = darkroom.dirCouplers,
                    onValueChange = { onDarkroom(darkroom.copy(dirCouplers = it)) },
                    onValueChangeFinished = onDarkroomCommit, valueRange = 0f..4f, snapStep = 0.1f,
                    majorStep = 1f, reduceMotion = reduceMotion, default = 1f)
            }
            // [r25] 这一项只能减弱，不能加强：引擎里 scatter_amount 的上限就是 1.0
            // （params.cpp:135），而 1.0 已经是胶片乳剂自身的散射。散射半径只有
            // 2.2 µm 核心 + 9.3 µm 拖尾 —— 在 1280 长边的预览里不足 1 个像素，
            // 所以拖动时画面几乎不动，**导出全尺寸才看得出**边缘那层柔光。把这句话
            // 写在控件下面，免得又被当成摆设。
            ParamBlock("光晕散射", "%.2f×".format(darkroom.halationScatter), note = "0–1 · 只能减弱") {
                TickerSlider(value = darkroom.halationScatter,
                    onValueChange = { onDarkroom(darkroom.copy(halationScatter = it)) },
                    onValueChangeFinished = onDarkroomCommit, valueRange = 0f..1f, snapStep = 0.05f,
                    majorStep = 0.5f, reduceMotion = reduceMotion, default = 1f)
            }
            Text("1.00× 为胶片乳剂原生散射，全尺寸导出时可见。",
                color = Dv.label3, fontSize = 11.sp, lineHeight = 13.sp,
                modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 2.dp))
        }

        // ================= 6 · 相机 =================
        Section("相机", "camera", 8, 8 in open, ::toggle,
        displayIndex = if (outputAdvanced) 8 else 8,
            // [第 9 轮 P0-5] 中立项写「无滤色片」，不再只写「无」被误读成空态
            trailing = { Label(CAMERA_FILTERS.firstOrNull { it.first == camera.filter }?.second ?: "无滤色片",
                color = Dv.label3, size = 10.5f) }) {
            ParamRow("镜头滤色片", "")
            ChipScroller(CAMERA_FILTERS.map { it.first to it.second }, CAMERA_FILTERS.indexOfFirst { it.first == camera.filter },
                { i -> onCamera(camera.copy(filter = CAMERA_FILTERS[i].first)); onCameraCommit() }, size = 11)
            Spacer(Modifier.height(8.dp))
            ParamRow("测光方式", "")
            ChipScroller(AE_METHODS.map { it.first to it.second }, AE_METHODS.indexOfFirst { it.first == camera.aeMethod },
                { i -> onCamera(camera.copy(aeMethod = AE_METHODS[i].first)); onCameraCommit() }, size = 11)
            Spacer(Modifier.height(8.dp))
            ParamBlock("镜头虚化", "%.0f µm".format(camera.lensBlur), note = "老镜头像差") {
                TickerSlider(value = camera.lensBlur, onValueChange = { onCamera(camera.copy(lensBlur = it)) },
                    onValueChangeFinished = onCameraCommit, valueRange = 0f..200f, snapStep = 5f,
                    majorStep = 50f, reduceMotion = reduceMotion, default = 0f)
            }

            // ===== [r98] 柔光镜 =====
            //
            // 放在「镜头虚化」旁边，是因为它们同属一类：都是**加在镜头里的东西**，
            // 而不是胶片或相纸的性质。区别是虚化是镜头没对好（所有频率一起软），
            // 柔光镜是故意的漫射（高光溢出来，暗部基本不动）—— 后者才是电影感
            // 和婚纱摄影里那种"发亮"的来源。
            //
            // 引擎侧见 `node_lens_blur`：进场先做 (1-p)E + p(K*E)，再走原本的虚化。
            // 关掉时那一段整个不执行，像素与开这一项之前逐字节相同。
            Spacer(Modifier.height(10.dp))
            SwitchRow("柔光镜", diffusion.active,
                { onDiffusion(diffusion.copy(active = it)); onDiffusionCommit() },
                note = "镜头前加一片柔光片")
            if (diffusion.active) {
                Spacer(Modifier.height(6.dp))
                ChipScroller(
                    DIFFUSION_FAMILIES,
                    DIFFUSION_FAMILIES.indexOfFirst { it.first == diffusion.family },
                    { i -> onDiffusion(diffusion.copy(family = DIFFUSION_FAMILIES[i].first)); onDiffusionCommit() },
                    size = 11
                )
                Spacer(Modifier.height(8.dp))
                // [r103] 三个旋钮的分工必须写在界面上，否则它们看起来都在"调柔光"，
                // 实际效果差着量级。实测等效模糊（1080 长边预览，单位 px）：
                //   黑柔 st0.5 → 1.3   st1.0 → 2.0   st2.0 → 2.7   st2.0+尺度2 → 5.4
                //   白柔 st0.5 → 4.6   st2.0 → 9.9   st2.0+尺度2 → 19.7
                //   漫射 st0.5 → 9.1   st2.0 → 19.5  st2.0+尺度2 → 39.1
                // 也就是说：**黑柔的半档在预览上几乎等于没开**（1.3 px），而漫射
                // 同档位是它的七倍。这不是 bug，是四支镜子的设计差别（黑柔靠吸收
                // 高光，gain 只有 0.75）；要明显就得选漫射、或者拉尺度。
                ParamBlock("强度", "%.2f".format(diffusion.strength),
                    note = "0–2 · 多少光被散出去，即反差降多少") {
                    TickerSlider(value = diffusion.strength,
                        onValueChange = { onDiffusion(diffusion.copy(strength = it)) },
                        onValueChangeFinished = onDiffusionCommit, valueRange = 0f..2f, snapStep = 0.05f,
                        majorStep = 0.5f, reduceMotion = reduceMotion, default = 1f)
                }
                ParamBlock("光晕尺度", "%.2f×".format(diffusion.scale),
                    note = "0.25–4 · 三层一起放大") {
                    TickerSlider(value = diffusion.scale,
                        onValueChange = { onDiffusion(diffusion.copy(scale = it)) },
                        onValueChangeFinished = onDiffusionCommit, valueRange = 0.25f..4f, snapStep = 0.05f,
                        majorStep = 1f, reduceMotion = reduceMotion, default = 1f)
                }
                ParamBlock("光晕暖度", "%+.2f".format(diffusion.warmth), note = "−1.5–1.5 · 负偏冷、正偏暖") {
                    TickerSlider(value = diffusion.warmth,
                        onValueChange = { onDiffusion(diffusion.copy(warmth = it)) },
                        onValueChangeFinished = onDiffusionCommit, valueRange = -1.5f..1.5f, snapStep = 0.05f,
                        majorStep = 0.5f, reduceMotion = reduceMotion, default = 0f)
                }
                // [r102] 镜片结构：把上面那支镜子拆成三层来调。放在强度/尺度/暖度
                // 之后，是因为它是"进阶"——前三个是正常用法，这一块是拆开来改形状。
                DiffusionStructureBlock(diffusion, onDiffusion, onDiffusionCommit, reduceMotion)
                Text("四支不是同一个效果的四档，是四张不同的点扩散函数。按「同档位有多明显」排：" +
                    "漫射最重（一层大范围的雾）> 白柔（整幅发亮、反差降）> 黑柔（靠吸收高光压住亮部，" +
                    "只留一圈亮边，四支里最淡）> 微光（最轻，只有很短的柔边）。" +
                    "同一档位下，漫射的等效模糊约是黑柔的七倍 —— 所以拿黑柔试「有没有效果」很容易误判，" +
                    "它本来就要拉到 1.5 以上才看得见。想立刻看到效果，选漫射，尺度拉到 2×。" +
                    "四支都「没有」芒线 —— 要芒线用下面的星芒。",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 13.sp,
                    modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 2.dp))
            }

            // ===== [r99] 星芒 =====
            //
            // 独立于柔光镜：柔光镜是散射（高光糊成一团），星芒是衍射（高光拉成
            // 十字射线）。真实器材是 Cross Screen 那种刻了细槽的滤片。两支可以
            // 同时开，顺序是"先柔光、后星芒"—— 与真实叠镜的顺序一致。
            //
            // 引擎侧见 `node_star_filter`：每条射线 = 沿射线一个长 sigma + 横跨
            // 一个短 sigma 的两次一维高斯，水平 + 垂直相加即十字。
            Spacer(Modifier.height(10.dp))
            SwitchRow("星芒", star.active,
                { onStar(star.copy(active = it)); onStarCommit() },
                note = "十字衍射星芒")
            if (star.active) {
                Spacer(Modifier.height(8.dp))
                ParamBlock("强度", "%.2f".format(star.strength), note = "0–2 · 默认 0.6，2 已经很凶") {
                    TickerSlider(value = star.strength,
                        onValueChange = { onStar(star.copy(strength = it)) },
                        onValueChangeFinished = onStarCommit, valueRange = 0f..2f, snapStep = 0.05f,
                        majorStep = 0.5f, reduceMotion = reduceMotion, default = 0.6f)
                }
                ParamBlock("射线长度", "%.2f×".format(star.length), note = "0.25–4 · 1× 约画幅短边 12%") {
                    TickerSlider(value = star.length,
                        onValueChange = { onStar(star.copy(length = it)) },
                        onValueChangeFinished = onStarCommit, valueRange = 0.25f..4f, snapStep = 0.05f,
                        majorStep = 1f, reduceMotion = reduceMotion, default = 1f)
                }
                Text("星芒由高光处产生十字射线，在点光源场景最明显。",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 13.sp,
                    modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 2.dp))
            }
        }

        Spacer(Modifier.height(18.dp))
    }
}

// ---------------------------------------------------------------- 小组件

/** 胶囊 chip 横滚（格式 / 比例 / 转向 / 光圈 / 滤片 / 测光共用）。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun <T> ChipScroller(items: List<Pair<T, String>>, selectedIndex: Int, onSelect: (Int) -> Unit, size: Int = 11) {
    // [r148.2] 横向滚动 → **自动换行**。
    //
    // 这一排以前是 horizontalScroll + 一整行胶囊：屏幕放不下时最后一颗
    // 就贴在面板圆角上被切掉半截 —— 真机上「裁剪比例」的 65:24 永远只剩
    // "65:2"。补尾部空白只是让它"能滚到头"，可用户不会去滚一排选项，
    // 他只会认定"这个选项显示不全"。现在按可用宽度换行：所有选项一次
    // 全在，行高最多多出 30dp。
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEachIndexed { i, (_, label) ->
            DvChip(label, i == selectedIndex, { onSelect(i) }, size = size)
        }
    }
}

/** 左标签 + 右侧胶囊枚举（片门/齿孔/载体/字面/位置/角落）。选项多时横向滚动。
 *  [disabled] 里的选项画成"暗、不可点"的胶囊：它在当前条件下**什么都不会发生**
 *  （比如没有 EXIF 时的 DATA 面），与其让用户点了没反应，不如当场说明。 */
@Composable
private fun EnumRow(
    title: String, options: List<String>, current: String, onSelect: (String) -> Unit,
    disabled: Set<String> = emptySet(),
    display: (String) -> String = { o -> if (o == "auto") "Auto" else o.replaceFirstChar { it.uppercase() } },
) {
    Row(Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Dv.label2, fontSize = Dv.Type.body.sp)
        Spacer(Modifier.width(10.dp))
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
            options.forEach { o ->
                if (o in disabled) {
                    Text(display(o), color = Dv.label3.copy(alpha = 0.5f), fontSize = 13.sp,
                        modifier = Modifier.padding(start = 12.dp, end = 14.dp))
                } else {
                    DvChip(display(o), current == o, { onSelect(o) }, size = 11)
                }
            }
        }
    }
}

/** 左标签 + 右侧说明 + 自绘开关（开关行统一 44dp 高，整行可点）。 */
@Composable
private fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, note: String? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp)
        .iosTap(pressDim = 0.65f) { onChange(!checked) }
        .padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Dv.label1, fontSize = Dv.Type.body.sp, letterSpacing = 0.2.sp)
            if (note != null) Text(note, color = Dv.label3, fontSize = 11.sp)
        }
        DvToggle(checked, onChange, desc = title)
    }
}


/** 叠片区的一行：左边标题 + 说明，右边一个按钮。 */
@Composable
private fun CompositeRow(
    title: String,
    desc: String,
    action: String,
    busy: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Dv.label1, fontSize = Dv.Type.body.sp, letterSpacing = 0.2.sp)
            Text(desc, color = Dv.label3, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DvActionKey(if (busy) "处理中…" else action, onClick = onClick, enabled = !busy)
    }
}

/**
 * [r102]「镜片结构」—— 把一支柔光镜拆成 核 / 晕 / 泛光 三层来调。
 *
 * ## 为什么值得单独给一块
 *
 * 四支镜子看起来完全不同，本质差别只有两组数：三层各自的 **λ**（散多远）和
 * **占比**（各占多少）。原厂那四组数是实测出来的（见 [DIFFUSION_SHAPES]），
 * 所以换镜子 = 换形状。可真实拍摄里常常出现"这支的核好看、但那支的雾才有味"
 * 的情况 —— 比如黑柔的紧致高光 + 漫射的大范围雾。以前做不到，现在等于能自己
 * 拼一支不存在的镜子。
 *
 * ## 两个滑杆分别改什么
 *
 * - **多重**（intensity）：改这一层在总散射里占的**比例**。注意它是配比，不是
 *   亮度 —— 三层是归一化的，三个一起拖等于没动。界面上因此显示百分比而不是
 *   原始值，拖的时候数字会跟着其他两层的百分比一起变，这是对的。
 * - **铺多开**（size）：改这一层的 λ 倍率，读数换算回 µm。1.00× 就是原厂。
 *
 * 两者都动不了"总共有多少光被散出去"—— 那是上面那个**强度**滑杆（引擎的
 * p_s）。所以想更浓是加强度，想换个形状是改这里。这个分工和真器材是同一件事：
 * 强度像"镜片有多浓"，结构像"这片玻璃把光散成什么样"。
 *
 * ## 为什么折叠着
 *
 * 展开是 6 个滑杆，在手机上会把整个相机面板顶长一倍。但配比条常驻 —— 它是
 * 这一块的信息主体（一眼看出这支镜子的重心在核还是在雾），点开才需要改。
 */
@Composable
private fun DiffusionStructureBlock(
    cfg: DiffusionCfg,
    onChange: (DiffusionCfg) -> Unit,
    onCommit: () -> Unit,
    reduceMotion: Boolean,
) {
    val shape = shapeOf(cfg.family)
    val split = diffusionSplit(cfg)
    val pct = listOf(
        (split.first * 100f).roundToInt(),
        (split.second * 100f).roundToInt(),
        (split.third * 100f).roundToInt(),
    )
    var open by remember { mutableStateOf(false) }
    // 默认停在「晕」：它是最值得改的一层，也是三支镜子里差别最大的一层。
    var layer by remember { mutableIntStateOf(1) }
    val atStock = cfg.atStock

    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Dv.rTile))
                .iosTap(pressDim = 0.8f) { open = !open }
                .padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("镜片结构", color = Dv.label2, fontSize = 13.sp, letterSpacing = 0.4.sp)
            Spacer(Modifier.width(6.dp))
            Label(if (atStock) "原厂" else "已调整",
                color = if (atStock) Dv.label3 else Dv.accent, size = 10.5f)
            Spacer(Modifier.weight(1f))
            if (!atStock) {
                // 复位只回六项结构，不动强度/尺度/暖度 —— 那三个是正常用法调出来的，
                // 用户点"复位"想复原的是刚拆开的那一层。
                Text("复位", color = Dv.accent, fontSize = 11.sp,
                    modifier = Modifier.clip(RoundedCornerShape(Dv.rTile))
                        .iosTap(pressDim = 0.7f, haptic = true) {
                            onChange(cfg.copy(coreIntensity = 1f, coreSize = 1f,
                                haloIntensity = 1f, haloSize = 1f,
                                bloomIntensity = 1f, bloomSize = 1f))
                            onCommit()
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp))
            }
            Text(if (open) "收起" else "展开", color = Dv.label3, fontSize = 11.sp,
                modifier = Modifier.padding(start = 8.dp, end = 2.dp))
        }

        // 配比条：三段宽度 = 归一化后三层各占多少。核最深、泛光最淡，因为
        // 越靠外的一层在画面上越"雾"，用颜色深浅跟着走一眼就能读出来。
        Row(Modifier.fillMaxWidth().height(5.dp).clip(androidx.compose.foundation.shape.CircleShape)
            .background(Dv.label4)) {
            Box(Modifier.weight(split.first.coerceAtLeast(0.002f)).fillMaxHeight()
                .background(Dv.accent.copy(alpha = 0.92f)))
            Box(Modifier.weight(split.second.coerceAtLeast(0.002f)).fillMaxHeight()
                .background(Dv.accent.copy(alpha = 0.54f)))
            Box(Modifier.weight(split.third.coerceAtLeast(0.002f)).fillMaxHeight()
                .background(Dv.accent.copy(alpha = 0.24f)))
        }

        AnimatedVisibility(
            visible = open,
            enter = fadeIn(tween(if (reduceMotion) 0 else 160)) +
                    expandVertically(tween(if (reduceMotion) 0 else 220)),
            exit = fadeOut(tween(if (reduceMotion) 0 else 110)) +
                   shrinkVertically(tween(if (reduceMotion) 0 else 160)),
        ) {
            val intensity = when (layer) {
                0 -> cfg.coreIntensity; 1 -> cfg.haloIntensity; else -> cfg.bloomIntensity
            }
            val size = when (layer) {
                0 -> cfg.coreSize; 1 -> cfg.haloSize; else -> cfg.bloomSize
            }
            val baseUm = when (layer) {
                0 -> shape.coreUm; 1 -> shape.haloUm; else -> shape.bloomUm
            }
            Column {
                Spacer(Modifier.height(9.dp))
                // 当前三层的中心 λ（已乘上各自的 size）。写"中心 λ"是因为引擎
                // 把每一层再摊成 2~4 个分量（`expand_group`），实际散布是从
                // center/spread 到 center×spread 的一段 —— 说"中心值"才不会
                // 让人以为泛光只有 380 µm 那么薄的一圈。
                Text("中心 λ 核 %.0f · 晕 %.0f · 泛光 %.0f µm".format(
                        shape.coreUm * cfg.coreSize, shape.haloUm * cfg.haloSize,
                        shape.bloomUm * cfg.bloomSize),
                    color = Dv.label3, fontSize = 11.sp,
                    modifier = Modifier.padding(start = Dv.Space.gutter))
                Spacer(Modifier.height(7.dp))
                DvChipGroup(listOf("核 ${pct[0]}%", "晕 ${pct[1]}%", "泛光 ${pct[2]}%"),
                    layer, { layer = it }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                ParamBlock("这一层多重", "%.2f".format(intensity),
                    note = "0–4 · 三层比的是配比，不是亮度") {
                    TickerSlider(
                        value = intensity,
                        onValueChange = { v ->
                            val next = when (layer) {
                                0 -> cfg.copy(coreIntensity = v)
                                1 -> cfg.copy(haloIntensity = v)
                                else -> cfg.copy(bloomIntensity = v)
                            }
                            // 三层同时为 0 时引擎 `resolve_family()` 会走 `total <= 0`
                            // 那条分支退回原厂形状，画面就和界面上写着的 0/0/0 对不上
                            // 了 —— 所以最后一项不许拖到 0。
                            if (next.coreIntensity + next.haloIntensity + next.bloomIntensity > 1e-4f)
                                onChange(next)
                        },
                        onValueChangeFinished = onCommit, valueRange = 0f..4f, snapStep = 0.05f,
                        majorStep = 1f, reduceMotion = reduceMotion, default = 1f)
                }
                ParamBlock("这一层铺多开", "%.2f×".format(size),
                    note = "越大越散，也越淡 · 原厂 %.0f µm".format(baseUm)) {
                    TickerSlider(value = size,
                        onValueChange = { v ->
                            onChange(when (layer) {
                                0 -> cfg.copy(coreSize = v)
                                1 -> cfg.copy(haloSize = v)
                                else -> cfg.copy(bloomSize = v)
                            })
                        },
                        onValueChangeFinished = onCommit, valueRange = 0.25f..4f, snapStep = 0.05f,
                        majorStep = 1f, reduceMotion = reduceMotion, default = 1f)
                }
                Text(
                    when (layer) {
                        0 -> "核是贴着高光的那圈锐边（原厂 10–20 µm）。黑柔的核占比最高 —— 它靠这一层压住高光，" +
                             "所以「高光边缘亮、画面不糊」。把核调小、晕调大，就是从黑柔往白柔的方向走。"
                        1 -> "晕是中距离光晕（原厂 50–200 µm）。电影感和婚纱那种整幅「发亮」几乎全来自这一层，" +
                             "也是四支镜子差别最大的一层（微光 50、漫射 200，差四倍）。"
                        else -> "泛光是铺得最开的那层雾（原厂 260–1000 µm）。漫射近一半是它，微光几乎没有 —— " +
                                "这就是「漫射很雾、微光很透」的根本原因，不是浓度不同。"
                    },
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 13.sp,
                    modifier = Modifier.padding(top = 4.dp, start = Dv.Space.gutter, end = Dv.Space.gutter)
                )
                // [r103] 这一句是整块里最重要的一句。三层 size 和"强度"看起来都在
                // 加强效果，实际方向相反：size 只改能量摊开的范围，不改总量，所以
                // 拉大 = 更淡。上一版没写这句，照着"泛光 2×"去试只会得到"没效果"。
                Text("六项参数调整形状而非强度；需增强效果请调整「强度」或「光晕尺度」。",
                    color = Dv.label3.copy(alpha = 0.8f), fontSize = 11.sp, lineHeight = 12.sp,
                    modifier = Modifier.padding(top = 5.dp, start = Dv.Space.gutter, end = Dv.Space.gutter))
            }
        }
    }
}
