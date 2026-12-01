package com.spektra.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.sp

/**
 * 界面骨架（r114）。
 *
 * 这一代所有"面"都走同一套构造：**[Modifier.glass] 或 [Modifier.cardSurface]**。
 * 上一代每处手写 `background + border(1px, 白 8%)`，结果是同一个界面里出现
 * 十几种略有差别的描边；差异小到看不见，合起来就是"没做过"。
 *
 * 三个共用的层级：
 *  · 顶栏 —— 一条浮在照片上的玻璃胶囊，四周留缝 10dp
 *  · 屏级栏 —— 全屏页的标题栏（返回 + 大标题 + 动作）
 *  · 底部表 —— 浮起的 sheet，四角 28dp，底边离屏幕 8dp
 */

// ================================================================ 顶栏

/**
 * 顶栏（r114）。
 *
 * 上一代是一条贴着屏幕上沿的**通栏**，底下压一根发丝线 —— 那是"网页"的做法：
 * 用一根线告诉人"这里是边界"。现在顶栏是一条**浮起来的玻璃胶囊**，四周有缝，
 * 照片在它下面继续延伸，边界由留白表达。
 *
 * 相机入口从"朱红方块"改成**琥珀实心圆**：圆是"按钮"最原始的形，方块是"格子"。
 * 它仍然是整屏唯一的有色实心面，仍然只代表一件事：主操作。
 */
@Composable
fun TopBar(
    liquid: LiquidSource? = null,
    onCamera: () -> Unit,
    onPickPhoto: () -> Unit,
    onGallery: () -> Unit,
    onMore: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            // [r130] top 8 → 0dp。状态栏是系统画的**不透明**色块（edge-to-edge
            // 下它盖住下面的一切），原来 8dp 的缝正好落在状态栏下面，被顶栏
            // 12dp 的投影填满 —— 那条从 y=170 开始一路加深的灰带（实测 20
            // 个色阶）就是用户反复说的「状态栏和顶栏之间的分割线」。
            // 顶边贴到状态栏下沿后，投影整段落进状态栏区域被盖住，缝里只剩
            // 纯纸色 —— 两次实测（top=8 与 top=2）都还留有可见灰带，只有 0
            // 能彻底消掉。
            .padding(start = 12.dp, end = 12.dp, top = 0.dp)
            .height(50.dp)
            // 阴影必须在 glass 之前：glass 内部会 clip 成圆角，
            // 顺序反了阴影会被裁掉（暗色界面上这层影子是"浮起来"的唯一证据）。
            // 胶囊，不是圆角矩形：条高 50dp、圆角取半高（100dp 会被平台夹到 25dp）。
            // iOS 26 的漂浮工具栏就是胶囊 —— 圆角小于半高时，它读起来仍然是一条"栏"，
            // 只有变成胶囊，它才变成一个"物件"。
            // [r130] 12 → 6dp：投影一半落进状态栏（看不见），剩下的一半也浅了一档。
            .shadow(elevation = 6.dp, shape = RoundedCornerShape(Dv.rChip), clip = false,
                ambientColor = Color.Black.copy(alpha = 0.45f),
                spotColor = Color.Black.copy(alpha = 0.45f))
            // 它比面板薄（tint 0.22 而不是 0.52）—— 顶栏面积小、也没有长文案要读，
            // 透一点才像"浮在取景器上的一块玻璃"。
            .clip(RoundedCornerShape(Dv.rChip))
            // [r127.1] 重新打开折射，但这次给采样留了外扩。
            //
            // r127.0 为了消白线把折射整个关掉，结果栏变成一块磨砂塑料 ——
            // 边缘没有弯折，就看不出"玻璃"两个字。白线的真因不是折射本身，
            // 而是**采样越界后被钳住**：边缘位移 20dp，采样点落在图层外，
            // 整段被钉在同一行。现在 refractionPad 按 max(blur, amount) 外扩，
            // 采样踩在栏外的真实内容上，边缘能弯、也不再有钳位分界。
            // 顶面用 0.22 的渐变柔光代替 1dp 白描边 —— 受光是一块面，不是一条线。
            // [r130] 从"磨砂板"改成"凸透镜玻璃"，四件事一起做：
            //  1. blur 10 → 4dp。糊得越狠越像磨砂；玻璃是清的，后面照片的轮廓
            //     要还在，只是边缘被弯折。
            //  2. 折射带 16 → 24dp、位移 14 → 34dp。位移是"弯多少"，34dp 才
            //     能把字/照片边缘明显吸进来；配合下面 depthEffect 的凸透镜项。
            //  3. depthEffect 0.9 → 1.45。这是"整块面像一片凸透镜"的关键 ——
            //     没有它只有边缘卷边，中间是平的，读起来就是一块贴膜。
            //  4. tint 0.22 → 0.14。白度只留够托住字，其余交给折射和受光。
            // 品类标准 · 精细版：顶栏是实色石墨胶囊，不再是一块银灰金属玻璃。
            .background(Dv.panelRaised.copy(alpha = 0.96f))
            .border(1.dp, Dv.Edge.idle, RoundedCornerShape(Dv.rChip))
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("DEYVA", color = Dv.label1, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            letterSpacing = 3.0.sp)
        Spacer(Modifier.weight(1f))
        // [r171.9.9] 顶栏图标收紧：热区 44 → 38dp、去掉中间的 2dp Spacer。
        // 图标本身尺寸不变（19–21dp），只是热区外圈瘦了 6dp —— 一排五个
        // 图标挨得更紧，同时 38dp 仍是可点的最小舒适热区。
        CameraEntry(onCamera)
        // [r171.9.8] 明/夜切换：一枚图标，跟相机入口同构（同样 iosTap）。
        ThemeToggle()
        DvIconButton(Glyph.Plus, "导入照片", onPickPhoto, tint = Dv.label1, glyphSize = 21.dp, box = 38.dp)
        DvIconButton(Glyph.Grid, "相册", onGallery, tint = Dv.label2, glyphSize = 19.dp, box = 38.dp)
        DvIconButton(Glyph.More, "更多", onMore, tint = Dv.label2, glyphSize = 19.dp, box = 38.dp)
    }
}

/**
 * 拍照入口（r122 重画）。
 *
 * 两版都没做对，原因不同：
 *
 *  · r120 是**饱和橙实心圆** —— 一排灰色线性图标里坐着一块不透明的色块，
 *    用户说「很突兀」。对，因为它不跟着玻璃受光。
 *  · r121 换成"淡琥珀底 + 琥珀描边"的圆 —— 底是透了，但**那个圆圈本身**
 *    还是突兀：顶栏是一条胶囊，里面再套一个正圆，两个几何体互相打架。
 *    用户的评价是「有个圆圈的不好看」。
 *
 * 这一版不再给它任何形状。它和旁边三枚图标**完全同构**（同一套描边、同一
 * 个热区），唯一多出来的是颜色 —— 琥珀。身份靠颜色表达，不靠加一个容器。
 * 这也是这一代唯一说得通的"主操作"标记：整条胶囊里只有它有颜色。
 */
/** 顶栏明/夜切换：单图标，点一下切换；图标本身用 Dv.accent 提示它是可操作项。 */
@Composable
private fun ThemeToggle() {
    val night = DvTheme.night.value
    Box(
        Modifier.size(38.dp)
            .semantics { contentDescription = if (night) "切换明亮界面" else "切换夜色界面" }
            .iosTap(pressScale = 0.90f, pressDim = 0.6f, haptic = true) { DvTheme.toggle() },
        contentAlignment = Alignment.Center,
    ) {
        ProGlyph(
            if (night) ProIcon.Sun else ProIcon.Moon,
            Dv.label2,
            Modifier.size(19.dp),
        )
    }
}

@Composable
private fun CameraEntry(onClick: () -> Unit) {
    Box(
        Modifier.size(38.dp)
            .semantics { contentDescription = "拍照" }
            .iosTap(pressScale = 0.90f, pressDim = 0.6f, haptic = true, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(Glyph.Camera, Dv.accent, 21.dp)
    }
}

/** 拖拽把手：36×5 的胶囊（5dp 是 iOS 的标准把手粗细，2dp 太细像划痕）。 */
@Composable
fun SheetGrabber(active: Boolean) {
    Box(
        Modifier.width(if (active) 40.dp else 36.dp).height(5.dp).clip(CircleShape)
            .background(if (active) Dv.label2 else Color.White.copy(alpha = 0.12f)),
    )
}

// ================================================================ 按钮

/** 主操作：琥珀胶囊 + 深褐字（白字在琥珀上只有 2.1:1）。 */
@Composable
fun DvPrimaryButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.height(38.dp).clip(CircleShape)
            .background(if (enabled) Dv.accent else Dv.Surface.flat)
            .iosTap(enabled = enabled, pressScale = 0.95f, pressDim = 0.9f, haptic = true, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label,
            color = if (enabled) Dv.accentInk else Dv.label3,
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
    }
}

/** 次要按钮：玻璃胶囊 + 一圈细边。等级靠"有没有颜色"，不靠第二种色相。 */
@Composable
fun DvGhostButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.height(38.dp)
            // [r135] 不再用 Modifier.shadow：它会把阴影画在半透明玻璃的**下面**，
            // 从里面透出一个内缩的暗矩形（"每个选项里有个长方形框框"）。
            // 浮起改由 glassBead 的环形软影表达，只落在形状外侧。
            // 暗世界里的次级键同样是实色石墨，不再用亮玻璃串珠
            .clip(RoundedCornerShape(Dv.rChip))
            .background(Dv.panelRaised)
            .border(1.dp, Dv.Edge.live, RoundedCornerShape(Dv.rChip))
            .iosTap(pressScale = 0.95f, pressDim = 0.85f, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Dv.label1, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

/**
 * 表内小按钮（r122）。
 *
 * 参数面板里有几个"重算 / 调整取景"这样的次级动作。它们原来写的是
 * `background(Surface.raised) + border(1dp, Surface.raised)` —— 翻亮之后
 * 那是**纯白底 + 纯白边**，在白面板上等于一个看不见的胶囊，只有四个字飘着。
 *
 * 现在是一枚真的玻璃扣：白 72%（要能托住字）、上缘受光、下缘一道影子、
 * 3dp 投影。30dp 高，和参数行的节奏一致。
 */
@Composable
fun DvMiniButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(30.dp)
            // [r148.2] 表内小键从玻璃扣改成**一枚刻线的实心键**：
            // 石墨底 + 1px 发丝边，没有高光、没有影子。它和参数行在同一条
            // 横线上，任何体积感都会让这一行看起来"鼓了一块"。
            .clip(RoundedCornerShape(Dv.rChip))
            .background(Dv.raisedHigh)
            .border(1.dp, Dv.separator, RoundedCornerShape(Dv.rChip))
            .iosTap(pressDim = 0.80f, haptic = true) { onClick() }
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Dv.label1, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ================================================================ 屏级栏

/**
 * 屏级栏（相册 / 观片台 / 已导出胶片 / 导出 / 批量冲洗）。
 *
 * 与上一代的差别：标题 20 → **26sp**，返回键从"一个裸箭头"变成**圆形玻璃按钮**。
 * 裸箭头在暗底上只有 16dp 的可视面积，用户经常点空；圆形给了它一个"按钮"的
 * 身份，也给了 44dp 的实体感。
 */
@Composable
fun DvScreenBar(
    title: String,
    meta: String? = null,
    liquid: LiquidSource? = null,
    onBack: (() -> Unit)? = null,
    /**
     * r134 暗底（如全屏看图的黑底）。默认 false 是亮底语义（近黑字）。
     * 暗底下玻璃透出黑，文字/图标必须换成白色系，否则"透明了但字没了"。
     * 注意：必须放在 trailing 之前，否则调用方的 trailing lambda 会被误判成本参数。
     */
    // [r171.9.9] 默认跟随主题：原来固定 true（白字），明亮主题下相册/
    // 观片台的顶栏变成深底配白字，返回箭头和标题淡得看不清。
    // 只有全屏看图那张黑底页面仍显式传 dark=true。
    dark: Boolean = false,
    /**
     * r171.9.9 灯箱关灯时顶栏随之暗下去的系数（0 = 正常，1 = 全暗）。
     * 观片台关灯后整块灯箱压暗，亮着的顶栏会像一条贴上去的白条。
     */
    dim: Float = 0f,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    // [r171.9.9] 文字色直接读主题 state，不走默认参数。
    //
    // 原来 `dark: Boolean = !DvTheme.night.value` 的默认值在调用点求值，
    // 明亮主题下相册/观片台那两处没显式传 dark 的调用，拿到的是**组合首次
    // 执行时**的 night 值（那时还是默认的 true），于是 dark=true → 白字
    // 画在白底上，返回箭头和标题几乎隐形（截图实测）。
    // 现在 body 内直接读 state，主题切换必然触发重组；dark 参数只保留
    // "强制白字"（全屏看图那张黑底页显式传 true）的语义。
    val lightInk = !DvTheme.night.value
    val d = dim.coerceIn(0f, 1f)
    val ink1 = if (dark) Color(0xFFF2F2EF) else if (lightInk) Color(0xFF1A1815) else Color(0xFFF1EFE9)
    val ink3 = if (dark) Color(0xFF8A8A86) else if (lightInk) Color(0xFF6E695F) else Dv.label3
    val backBg = if (dark) Color(0x1AFFFFFF) else if (lightInk) Color.Black.copy(alpha = 0.06f) else Dv.Surface.raised
    // 关灯：文字往暗里压，背景跟着灯箱一起沉下去；不用改布局，只改颜色。
    // 暗下去的是背景；文字只压到中性灰，仍要在近黑顶栏上读得清。
    val ink1Dim = if (d <= 0f) ink1 else androidx.compose.ui.graphics.lerp(ink1, Color(0xFFA8A29A), d)
    val ink3Dim = if (d <= 0f) ink3 else androidx.compose.ui.graphics.lerp(ink3, Color(0xFF7E7A74), d)
    val barBg = if (d <= 0f) Dv.panelRaised.copy(alpha = 0.96f)
                else androidx.compose.ui.graphics.lerp(Dv.panelRaised, Color(0xFF121114), d).copy(alpha = 0.96f)
    val barEdge = if (d <= 0f) Dv.Edge.idle else androidx.compose.ui.graphics.lerp(Dv.Edge.idle, Color(0xFF2C2A28), d)
    // [r115] 屏级栏从"贴顶通栏"改成**浮起的玻璃胶囊** —— 和主界面顶栏同一件东西。
    //
    // 上一代它是通栏 + 26sp 大标题：那是网页的 page header，靠一条边线和正文分开。
    // 现在它是浮的：左右各留 8dp、四角胶囊、外投影、背后是页面自己的内容。
    // 四个子界面（相册 / 观片台 / 已导出 / 批量）因此有了同一个"顶"，用户从
    // 任何一页进来都不需要重新认一遍界面。
    //
    // 标题从 26 → 19sp：胶囊的内高只有 56，26sp 的中文上下会顶到圆角上，
    // 看起来像"字把胶囊撑破了"。19sp 是 iOS 导航栏大字以外的最大值。
    Row(
        Modifier.fillMaxWidth()
            .padding(start = Dv.Space.float, end = Dv.Space.float, top = Dv.Space.float)
            .height(52.dp)
            // [r135] 屏级栏也走 ringShadow。它是半透明玻璃（tint 0.16~0.26），
            // 12dp 的平台阴影会从内部透出一圈暗框 —— 在已导出 / 批量冲洗 /
            // 观片台这些**没有采样源**的页面上最明显（顶栏退化成填充玻璃）。
            // [r171.9.9] 明亮主题下去掉 ringShadow：6 圈黑 stroke 在浅色底上
            // 读成顶栏外一圈灰光晕，违反极简。明亮主题用一条发丝边就够。
            .then(if (DvTheme.night.value && d < 0.5f) Modifier.ringShadow(Dv.rChip, 12.dp) else Modifier)
            .clip(RoundedCornerShape(Dv.rChip))
            // 品类标准 · 精细版：屏级栏是实色石墨胶囊，不再套液态金属渐变。
            // 顶栏只有 52dp 高，折射几乎看不出来，却把整条栏抬成一块银灰亮片；
            // 在近黑舞台里它比照片还抢眼，违反 Photo-First。
            .background(barBg)
            .border(1.dp, barEdge, RoundedCornerShape(Dv.rChip))
            .padding(start = if (onBack != null) 7.dp else 16.dp, end = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            Box(
                Modifier.size(34.dp).clip(CircleShape)
                    .background(backBg)
                    .border(1.dp, backBg, CircleShape)
                    .semantics { contentDescription = "返回" }
                    .iosTap(pressScale = 0.90f, pressDim = 0.5f, haptic = false) { onBack() },
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.foundation.Canvas(Modifier.size(14.dp)) {
                    val w = size.width; val h = size.height
                    val st = 1.9.dp.toPx()
                    drawLine(ink1Dim, Offset(w * 0.62f, h * 0.14f), Offset(w * 0.30f, h * 0.5f),
                        strokeWidth = st, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(ink1Dim, Offset(w * 0.30f, h * 0.5f), Offset(w * 0.62f, h * 0.86f),
                        strokeWidth = st, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
            Spacer(Modifier.width(11.dp))
        }
        Text(title, color = ink1Dim, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.2).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (meta != null) {
            Spacer(Modifier.width(8.dp))
            Text(meta, color = ink3Dim, fontSize = 12.sp, fontFamily = Dv.mono,
                modifier = Modifier.padding(top = 3.dp))
        }
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

// ================================================================ 底部表

/**
 * 底部表（更多 / 恢复默认 / 关于 / 删除确认 / 诊断日志 / 配方）。
 *
 * **浮起**的 sheet：左右各 8dp、底部 8dp、四角 28dp。上一代是全宽贴底 +
 * 顶部一条朱红规线 —— 全宽贴底是 Android 的 dialog 形态，"浮起"才是 iOS 26 的。
 * 差别看起来只是几个 dp，但它决定了这块面是"屏幕的一部分"还是"一张卡片"。
 */
@Composable
fun DvSheet(
    title: String,
    meta: String? = null,
    liquid: LiquidSource? = null,
    onDismiss: () -> Unit,
    /**
     * r136.2 起：长文正文档要用**不透光**的面板。
     *
     * 默认 0.28 的白是给"半屏的工具表"调的：底下是照片或模糊色光，玻璃透过去
     * 是质感。可许可全文、诊断日志这类东西是**整页的连续段落**，纸后面还有另一页
     * 字 —— 透上来的每一行都和正文错位叠加，读三行就晕。这不是"不够玻璃"，
     * 是拿错了材质：印刷品用的是纸，不是玻璃。
     *
     * 置 true 后 tint 到 0.94，几乎不透字，但仍保留 blur / rim / specular /
     * 圆角与投影 —— 它看起来还是一张浮起的玻璃面，只是这张玻璃是磨砂白，
     * 不会让背后的字穿过来。
     */
    opaque: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    // [r115] 底部表补上三件事，这三件都是"手感"，不是"样式"：
    //
    //  1. **入场**：上一代是直接出现 —— 点一下「更多」，一张 86% 高的面板就
    //     凭空在那儿了。人眼会把这读成"页面刷新过"。现在 scrim 先淡入，面板
    //     从下 26dp 处带一点过冲落位（spring 0.86），240ms。
    //  2. **下滑关闭**：iOS 的底部表永远可以抓住把手往下拽。上一代只能点空白处
    //     或那个小 ×，拇指在屏幕底下时要跨半个屏幕去够 ×。
    //  3. **越界阻尼**：向上拽只给 1/4 的位移，出现"拽不动但手指有反馈"。
    val vis = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        // [r117] 入场也是 tween + iOS 曲线，位移从 26dp 提到 36dp。
        // 弹簧的过冲在"整块面板从屏幕外滑进来"这件事上是减分的：它让面板
        // 先冲过头再退回来，而 iOS 的 sheet 是一路减速、稳稳落位。
        vis.animateTo(1f, tween(Motion.GLIDE, easing = Motion.glide))
    }
    var drag by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val lden = androidx.compose.ui.platform.LocalDensity.current
    val dismiss: () -> Unit = {
        scope.launch {
            // 退场比进场快（约 0.6×），这是全局规则
            vis.animateTo(0f, tween(200, easing = Motion.glide))
            onDismiss()
        }
    }
    // [r118] scrim 和面板**错峰**。
    //
    // 上一版两者由同一个 `vis` 驱动，于是同一个时长内一起开始、一起结束 ——
    // 这是"整块闪了一下"的典型。iOS 的 modal 是：背景先暗下来（它只是
    // "把注意力挪走"），面板随后才落位（它才是内容）。
    //
    // 这里让 scrim 用 1.6 倍的进度：前 60% 时间就到满，剩下的 40% 里
    // 面板还在往下走。两个动作因此读得出先后。
    Box(Modifier.fillMaxSize()
        .background(Color.Black.copy(alpha = 0.20f * (vis.value * 1.6f).coerceIn(0f, 1f)))
        .iosTap(pressDim = 1f) { dismiss() }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val cap = maxHeight * 0.86f
            // 位移 36 → 44dp，并配一个 0.96 → 1 的缩放（原点在底部中心）。
            // 只平移会让面板读成"一块被推上来的板"；带一点点放大的话，
            // 它是"从下缘长出来的一张纸"—— 这才是 sheet 的物理比喻。
            val enter = with(lden) { (1f - vis.value) * 44.dp.toPx() }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                    .heightIn(max = cap)
                    .imePadding()
                    .graphicsLayer {
                        translationY = enter + drag
                        alpha = vis.value
                        val s = 0.96f + 0.04f * vis.value
                        scaleX = s; scaleY = s
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                    }
                    .shadow(elevation = 22.dp, shape = RoundedCornerShape(Dv.rSheet), clip = false,
                        ambientColor = Color.Black, spotColor = Color.Black)
                    .clip(RoundedCornerShape(Dv.rSheet))
                    // 品类标准 · 精细版：底部表是一张**实色石墨面板**，不是半透明灰板。
                    // 液态玻璃在暗色世界里的 tint 混合会把它抬成一块中灰，压在照片上
                    // 就是一层洗不掉的雾 —— 这也是 Halide / Linear 从不做的事。
                    // 只留一层 1dp 顶部亮沿表达厚度，其余靠投影。
                    .background(if (opaque) Dv.panel else Dv.panel.copy(alpha = 0.97f))
                    .border(1.dp, Dv.Edge.idle, RoundedCornerShape(Dv.rSheet))
                    .clickable(remember { MutableInteractionSource() }, indication = null) {}
                    // 内容层再压一层实色：某些页面在父级另挂了液态采样层，
                    // 光改外层 tint 压不住它透上来的白雾。内容层必须自己是不透光的纸。
                    .background(Dv.panel)
                    .padding(bottom = 6.dp),
            ) {
                Box(
                    Modifier.fillMaxWidth().height(24.dp)
                        .pointerInput(Unit) {
                            val h = size.height.toFloat()
                            detectVerticalDragGestures(
                                onDragEnd = {
                                    if (drag > h * 0.9f) dismiss()
                                    else scope.launch {
                                        animate(
                                            drag, 0f,
                                            animationSpec = spring(
                                                dampingRatio = 0.85f,
                                                stiffness = Spring.StiffnessMediumLow),
                                        ) { v, _ -> drag = v }
                                    }
                                },
                            ) { change, dy ->
                                change.consume()
                                drag = if (dy > 0f) drag + dy else drag + dy * 0.25f
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) { SheetGrabber(active = false) }
                Row(
                    Modifier.fillMaxWidth().height(46.dp).padding(start = Dv.Space.gutter, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, color = Dv.label1, fontSize = Dv.Type.title.sp,
                        fontWeight = FontWeight.SemiBold)
                    if (meta != null) {
                        Spacer(Modifier.width(8.dp))
                        // [r122] 必须限行：版本号（v0.8.178-r122）比标题还长时，
                        // 这个 Text 会自己换行再被裁掉，屏幕上只剩 "v0.8.178-r12" 半截。
                        Text(meta, color = Dv.label3, fontSize = 11.sp, fontFamily = Dv.mono,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.weight(1f))
                    DvIconButton(Glyph.Close, "关闭", dismiss, tint = Dv.label2,
                        box = 38.dp, glyphSize = 15.dp, bg = Dv.Surface.raised)
                }
                Spacer(Modifier.height(2.dp))
                content()
            }
        }
    }
}

// ================================================================ 表内行 / 格

/**
 * 方格动作（更多）。两列、圆角小卡片、缝隙 8dp。
 *
 * 上一代是"1px 横竖线切出的表格"：读起来像报价单。这一代每格是一张
 * 独立的小卡（白 5% + 上亮下暗描边），格子之间是真的缝 —— 视觉上它们是
 * "一叠选项"，不是"一张表的两栏"。
 */
@Composable
fun RowScope.ActionCell(
    label: String,
    note: String? = null,
    danger: Boolean = false,
    right: Boolean = true,
    index: Int? = null,
    onClick: () -> Unit,
) {
    Column(
        Modifier.weight(1f).heightIn(min = 74.dp)
            // [r148.2] 方格不再浮起。玻璃四层 + 7dp 环影在近黑面板上等于
            // 一块块发亮的贴片，七格排开就是"更多"页最吵的部分。现在它是
            // **机身面板上的一个凹位**：一格极淡的石墨 + 1px 发丝边。
            .clip(RoundedCornerShape(Dv.rBtn))
            .background(Dv.panelRaised)
            .border(1.dp, Dv.separator, RoundedCornerShape(Dv.rBtn))
            .iosTap(pressScale = 0.98f, pressDim = 0.6f, haptic = true) { onClick() }
            .padding(start = 14.dp, end = 12.dp, top = 13.dp, bottom = 13.dp),
    ) {
        Text(label, color = if (danger) Dv.red else Dv.label1, fontSize = 14.sp,
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (note != null) {
            Spacer(Modifier.height(3.dp))
            Text(note, color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 方格盘里空出来的那半格。 */
@Composable
fun RowScope.EmptyCell() {
    Box(Modifier.weight(1f).heightIn(min = 74.dp))
}

/**
 * 表里的一行（次级动作）。
 *
 * [r123] 从"52dp 的平涂行"改成**一行玻璃**。
 *
 * 上一版只在按下时铺一层白，静止时它和表完全同色 —— 在「关于」那种一整页
 * 六七个入口的表里，用户看到的是七行字，不是七个按钮（原话："关于的界面，
 * 它们的玻璃效果不够突出"）。现在每行是一枚上亮下暗、上白下深、带 3dp 投影
 * 的玻璃条，行与行之间留 4dp 缝：读起来是"一叠玻璃扣"，不是一个列表。
 *
 * 总高仍然是 52dp（50 + 上下各 1dp 的呼吸），所以任何一页的版式都不用重排。
 */
@Composable
fun ActionRow(label: String, danger: Boolean = false, onClick: () -> Unit) {
    // [r148.2] 「关于」界面那一叠玻璃条**全部拆掉**。
    //
    // 原来每行是一枚独立的玻璃扣（上亮下暗 + 6dp 环影）：在一张已经浮起来
    // 的表里再叠七颗玻璃，用户的原话是"非常突兀"。而且它和下面的发丝线、
    // 上面的正文字号完全不是一套语言 —— 一张清单变成了七张卡片。
    //
    // 现在就是一张**清单**：一行 50dp、字左对齐、行底一根缩进发丝线，
    // 右侧一个 "›" 表示这行可以去。层级交给纸面本身，不再叠材料。
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(50.dp)
                .iosTap(pressDim = 0.55f) { onClick() }
                .padding(start = Dv.Space.gutter, end = Dv.Space.gutter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = if (danger) Dv.red else Dv.label1, fontSize = 14.sp,
                letterSpacing = 0.2.sp)
            Spacer(Modifier.weight(1f))
            Text("›", color = Dv.label4, fontSize = 16.sp,
                modifier = Modifier.padding(bottom = 1.dp))
        }
        Box(Modifier.fillMaxWidth().padding(start = Dv.Space.gutter).height(1.dp)
            .background(Dv.separator.copy(alpha = 0.55f)))
    }
}

/** 表里的分组小标题。 */
@Composable
fun SheetGroup(text: String, index: Int? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter,
            top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (index != null) {
            Text("%02d".format(index), color = Dv.label4, fontSize = 11.sp, fontFamily = Dv.mono)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = Dv.label3, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp)
    }
}

/**
 * 悬在画面上的状态提示。
 *
 * r148.3：底从"米白纸"改成深色浮层。
 *
 * 原来写的是 `fill = 0xF2FFFFFF`（近白）配 `Dv.label1`（#F1EFE9）—— 翻黑之后
 * 这就是白底白字，对比度 1.02:1，"已导入 4032×3024，正在冲洗…" 这类话根本读不出来。
 * 这处注释和 [DvToggle] 的轨道是同一批残留：当年整个界面上真的铺着米白纸，
 * 白底配深字是对的；改成黑铝机身之后没人回头看它。
 *
 * 现在是一条比底亮一级的暗面 + 一根同色发丝边（琥珀 / 失败用红）。它要浮在
 * 照片上，所以底必须接近不透明 —— 半透明会在亮照片上被冲淡，字又没了。
 */
@Composable
fun StatusPill(text: String, warn: Boolean) {
    val tint = if (warn) Dv.red else Dv.accent
    Row(
        Modifier.clip(RoundedCornerShape(Dv.rChip))
            .background(if (warn) Color(0xF2201416) else Color(0xF21C1C22))
            .border(1.dp, tint.copy(alpha = 0.30f), RoundedCornerShape(Dv.rChip))
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(tint))
        Text(text, color = if (warn) Dv.red else Dv.label1, fontSize = 12.sp, maxLines = 2)
    }
}

// ================================================================ 空状态

/**
 * 空状态（r114）。
 *
 * 上一代是一张四角带朱红角标的空画框 —— 角标是这一代之前最"设计感"的一处，
 * 也是最假的一处：真实相机没有角标，那是视频剪辑软件的时间线。
 *
 * 这一代回到一张**浮在黑色里的空相纸**：圆角、微亮的纸面、一道顶部高光、
 * 下方一行标题和两个胶囊按钮。它没有装饰，但它是"实体"。
 */
@Composable
fun EmptyStage(onImport: () -> Unit, onCamera: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val availH = if (maxHeight.value.isFinite() && maxHeight.value > 0f) maxHeight else 420.dp
        val availW = if (maxWidth.value.isFinite() && maxWidth.value > 0f) maxWidth else 320.dp
        // [r148.1] 空状态必须**装得进舞台**。
        //
        // 以前相框高度写的是 `(availH - 160.dp).coerceIn(96.dp, 300.dp)`：那个
        // 96dp 的下限是硬的，面板在半开档时舞台只剩 ~220dp，96 + 160 直接超出去，
        // 底下两枚按钮被舞台下沿（也就是面板上沿）横切掉一半 —— 真机上就是
        // "按钮只露出上半截"。
        // 现在按可用高度倒算：先留出文案块 + 按钮的固定开销，剩下的才给相框；
        // 剩得太少（< 72dp）就干脆不画框，只留字和入口，保证永远不被切。
        val blockH = 132.dp
        val gapL = if (availH < 300.dp) 14.dp else Dv.Space.l
        val frameH = (availH - blockH - gapL).coerceIn(0.dp, 300.dp)
        val showFrame = frameH >= 72.dp
        val frameW = minOf(availW - 64.dp, frameH * 1.44f)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (showFrame) {
                Box(
                    Modifier.width(frameW).height(frameH)
                        // [r135] 26dp 的平台阴影 + 78% 白的玻璃 ⇒ 阴影从内部透出，
                        // 真机上这只"空相框"里会多出一个内缩的矩形轮廓。
                        // 换 ringShadow，阴影只留在外缘。
                        // [r171.9.8] 明亮主题：不用 glass（白边/白雾在米白底上
                        // 叠出内缩轮廓），也不用 ringShadow（6 圈黑 stroke 在浅底
                        // 上读成一层灰框）。相框是**不透明**的，可以安全用原生
                        // shadow；夜色仍保留原来的 glass + ringShadow。
                        .then(if (DvTheme.night.value) Modifier
                            .ringShadow(Dv.rCard, 26.dp)
                            .glass(radius = Dv.rCard, fill = Dv.Surface.raised,
                                rimTop = 0.22f, rimBottom = 0.08f, topHaze = 0.10f)
                        else Modifier
                            .shadow(10.dp, androidx.compose.foundation.shape.RoundedCornerShape(Dv.rCard),
                                ambientColor = Color.Black.copy(alpha = 0.10f),
                                spotColor = Color.Black.copy(alpha = 0.10f))
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(Dv.rCard))
                            .background(Dv.panelRaised)
                            .border(1.dp, Dv.Edge.idle, androidx.compose.foundation.shape.RoundedCornerShape(Dv.rCard))),
                    contentAlignment = Alignment.Center,
                ) {
                    GlyphIcon(Glyph.Roll, Dv.label3, if (frameH < 110.dp) 32.dp else 46.dp)
                }
                Spacer(Modifier.height(gapL))
            }
            Text("还没有照片", color = Dv.label1, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                letterSpacing = (-0.2).sp)
            Spacer(Modifier.height(6.dp))
            Text("可导入照片或使用相机拍摄。", color = Dv.label3, fontSize = 13.sp)
            Spacer(Modifier.height(gapL))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DvPrimaryButton("导入照片", onClick = onImport)
                DvGhostButton("用相机拍", onClick = onCamera)
            }
        }
    }
}
