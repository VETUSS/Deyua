package com.spektra.android

import androidx.compose.foundation.Image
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.paint
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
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
    /** [第 11 轮] 对焦入口移到相机按钮左侧，与顶栏线性图标同风格。 */
    focusOn: Boolean = false,
    onFocus: () -> Unit = {},
) {
    val night = DvTheme.night.value
    val theme = if (night) "night" else "day"
    // [v2.5 规格 §4.1] 通栏背景贴图 1440×172 → 46dp、贴顶无投影，不缩放不 tint
    Box(Modifier.fillMaxWidth().height(46.dp)) {
        Image(
            painterResource(if (night) R.drawable.skin_topbar_night else R.drawable.skin_topbar_day),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )
        Row(
            Modifier.fillMaxSize().padding(start = 16.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 字标：衬线 17sp、label 色，垂直中线距顶 20dp（46dp 行内略上移）
            Text("DEYVA", color = Dv.label1, fontSize = 17.sp, fontWeight = FontWeight.Normal,
                letterSpacing = 2.sp, fontFamily = Dv.serif)
            Spacer(Modifier.weight(1f))
            // 六枚线性图标：24dp 原色直出、40dp 热区、间距 10dp
            Box {
                DvSkinIcon(
                    if (night) R.drawable.ic_dv_focus_night else R.drawable.ic_dv_focus_day,
                    "点选对焦", onFocus,
                )
                if (focusOn) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(bottom = 6.dp, end = 6.dp)
                            .size(4.dp).clip(CircleShape).background(Dv.label1)
                    )
                }
            }
            CameraEntry(if (night) R.drawable.ic_dv_camera_night else R.drawable.ic_dv_camera_day, onCamera)
            ThemeToggle()
            DvSkinIcon(if (night) R.drawable.ic_dv_plus_night else R.drawable.ic_dv_plus_day,
                "导入照片", onPickPhoto)
            DvSkinIcon(if (night) R.drawable.ic_dv_reel_night else R.drawable.ic_dv_reel_day,
                "相册", onGallery)
            DvSkinIcon(if (night) R.drawable.ic_dv_more_night else R.drawable.ic_dv_more_day,
                "更多", onMore)
        }
    }
}

/** 顶栏皮肤图标：40dp 热区、24dp 原色 PNG，语义与点击行为原样保留。 */
@Composable
private fun DvSkinIcon(res: Int, desc: String, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp)
            .semantics { contentDescription = desc }
            .iosTap(pressScale = 0.92f, pressDim = 0.72f, haptic = true, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(painterResource(res), contentDescription = null,
            contentScale = ContentScale.Fit, modifier = Modifier.size(24.dp))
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
 * 个热区、同一个 label2 图标色）。第 2 轮裁定 F5 收回了早先的琥珀标记：
 * 琥珀只允许出现在导出键、页签指针、改点、accentText 当前值这 4 处。
 */
/**
 * 顶栏明/夜切换（日光环）。
 *
 * r171.9.92：两处对齐：① 图标统一表达「当前皮肤」（日光=太阳、夜色=月亮），
 * 和相机顶栏的皮肤钮同义，不再一个表当前、一个表目标；② 加 1px 发丝环，
 * 让这枚「日光环」在纸白顶栏里有明确的落点与按压轮廓（ui-ux-pro-max:
 * Border and divider visibility / Stable Interaction States）。
 */
@Composable
private fun ThemeToggle() {
    val night = DvTheme.night.value
    val res = if (night) R.drawable.ic_dv_sun_night else R.drawable.ic_dv_moon_day
    DvSkinIcon(res, if (night) "切换明亮界面" else "切换夜色界面") { DvTheme.toggle() }
}

@Composable
private fun CameraEntry(res: Int, onClick: () -> Unit) {
    DvSkinIcon(res, "拍照", onClick)
}

/** 拖拽把手：规格 §2.2 的 36×4dp 胶囊、圆角 2dp、颜色 label3 40%。 */
@Composable
fun SheetGrabber(active: Boolean) {
    Box(
        Modifier.width(36.dp).height(4.dp).clip(CircleShape)
            .background(if (active) Dv.label2.copy(alpha = 0.65f) else Dv.label3.copy(alpha = 0.40f)),
    )
}

// ================================================================ 按钮

/** 主操作：琥珀胶囊 + 深褐字（白字在琥珀上只有 2.1:1）。 */
/** [v2.5 规格 §4.5 / §4.8] 主按钮 skin_export_key 52dp + 中心文字。 */
/** exportStyle 仅给两处导出弹层底部主操作，其它次操作保持原样。 */
@Composable
fun DvPrimaryButton(
    label: String,
    enabled: Boolean = true,
    exportStyle: Boolean = false,
    onClick: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    if (exportStyle) {
        DvExportKey(
            label = label, enabled = enabled, pressed = pressed,
            onPressedChange = { pressed = it }, onClick = onClick,
            modifier = Modifier.offset(y = -8.dp),
        )
        return
    }
    Box(
        Modifier.size(52.dp)
            .graphicsLayer {
                val s = if (pressed) 0.96f else 1f
                scaleX = s; scaleY = s
                alpha = if (enabled) 1f else 0.62f
            }
            .paint(painterResource(R.drawable.skin_export_key), contentScale = ContentScale.Fit)
            .iosTap(enabled = enabled, pressScale = 1f, pressDim = 1f, haptic = true,
                onPressedChange = { pressed = it }, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color(0xFFFFF3E6),
            fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
    }
}

/**
 * [增量素材 §3] v5 齐平烧釉导出键：44dp 无字碟面 + 下方 10sp 蚀刻「导出」字。
 *
 * 整组 52×76dp 为点击与语义节点，中心对齐旧 52dp 按钮中心；按下 scale 0.96 沿用旧弹簧。
 * 日景刻槽下缘受光（亮边在下）、夜景上缘落影（暗边在上），两层 Text 叠放不用模糊阴影。
 */
@Composable
fun DvExportKey(
    label: String = "导出",
    enabled: Boolean = true,
    pressed: Boolean = false,
    onPressedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val night = DvTheme.night.value
    val res = if (night) R.drawable.skin_export_key_night else R.drawable.skin_export_key_day
    val mainCol = if (night) Color(0xFFB2ABA3) else Color(0xFF6F655C)
    val etchCol = if (night) Color(0xFF050506).copy(alpha = 0.75f)
                  else Color(0xFFFFF8EE).copy(alpha = 0.55f)
    val etchY = if (night) 61.dp else 63.dp
    val style = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        letterSpacing = 0.6.sp,
    )
    Box(
        modifier
            .size(52.dp, 76.dp)
            .graphicsLayer {
                val s = if (pressed) 0.96f else 1f
                scaleX = s; scaleY = s
                alpha = if (enabled) 1f else 0.62f
            }
            .semantics { contentDescription = "导出" }
            .iosTap(enabled = enabled, pressScale = 1f, pressDim = 1f, haptic = true,
                onPressedChange = onPressedChange, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(res), contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(44.dp).align(Alignment.Center),
        )
        Text(label, color = etchCol, style = style, maxLines = 1,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = etchY))
        Text(label, color = mainCol, style = style, maxLines = 1,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = 62.dp))
    }
}

/** [v2.5 规格 §4.8] 次按钮文字按钮 accentText，不套胶囊与描边。 */
@Composable
fun DvGhostButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.height(38.dp).padding(horizontal = 12.dp)
            .iosTap(pressScale = 0.96f, pressDim = 0.85f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Dv.accentText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

/** 表内文字小按钮。 */
@Composable
fun DvMiniButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(30.dp).padding(horizontal = 8.dp)
            .iosTap(pressDim = 0.80f, haptic = true) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Dv.accentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
     * r171.9.92：固定暗色台面（观片台灯箱）用：顶栏的底、边、字全部走灯箱
     * 专用暗玻璃 token，不跟随全局日光色板。否则日光模式下观片台是黑灯箱，
     * 顶栏和上面的按钮却套了浅色 Surface（黑 6%）→ 灰扑扑、边界糊。
     */
    darkSurface: Boolean = false,
    /**
     * r171.9.9 灯箱关灯时顶栏随之暗下去的系数（0 = 正常，1 = 全暗）。
     * 观片台关灯后整块灯箱压暗，亮着的顶栏会像一条贴上去的白条。
     */
    dim: Float = 0f,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val lightInk = !DvTheme.night.value
    val d = dim.coerceIn(0f, 1f)
    // [r171.9.95] 屏级栏统一暖色温：象牙白 / 深焙褐 / 暖炭，不再出现中性灰或冷白。
    val ink1 = if (dark || darkSurface) Color(0xFFF7EDE0) else if (lightInk) Color(0xFF2A1C12) else Color(0xFFF7EDE0)
    val ink3 = if (darkSurface) Color(0xFFAD937C)
               else if (dark) Color(0xFF9C8570)
               else if (lightInk) Color(0xFF755A43) else Dv.label3
    val backBg = if (darkSurface) Color(0x26FFE6BF)
                 else if (dark) Color(0x1AFFE6BF)
                 else if (lightInk) Color(0xFF4A2E16).copy(alpha = 0.06f) else Dv.Surface.raised
    // 关灯：文字往暗里压，背景跟着灯箱一起沉下去；不用改布局，只改颜色。
    val ink1Dim = if (d <= 0f) ink1 else androidx.compose.ui.graphics.lerp(ink1, Color(0xFFB39477), d)
    val ink3Dim = if (d <= 0f) ink3 else androidx.compose.ui.graphics.lerp(ink3, Color(0xFF8C725A), d)
    // 暗台面顶栏用暖炭片基；alpha 覆盖成不透明时仍与灯箱同色温。
    val baseBg = if (darkSurface) Color(0xFF2D221A) else Dv.panelRaised
    val barBg = if (d <= 0f) baseBg.copy(alpha = if (darkSurface) 0.90f else 0.96f)
                else androidx.compose.ui.graphics.lerp(baseBg, Color(0xFF18110C), d).copy(alpha = 0.96f)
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
            .then(if (DvTheme.night.value && !darkSurface && d < 0.5f) Modifier.ringShadow(Dv.rGlass, 12.dp) else Modifier)
            // [r171.9.97] 屏级栏与顶栏同一几何家族：16dp 圆角矩形 + 两层暖光，
            // 不再叠第二道外描边；暗台面语义已由暖炭底色承担。
            .instrumentSurface(Dv.rGlass, base = barBg, elevated = !DvTheme.night.value)
            .padding(start = if (onBack != null) 7.dp else 16.dp, end = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            var backPressed by remember { mutableStateOf(false) }
            Box(
                Modifier.size(34.dp)
                    .machinedKey(10.dp, base = backBg, pressed = backPressed, ring = true)
                    .semantics { contentDescription = "返回" }
                    .iosTap(pressScale = 0.92f, pressDim = 0.75f, haptic = false,
                        onPressedChange = { backPressed = it }) { onBack() },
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
    /** [第 9 轮 P0-6] 皮肤弹层：根底 skin_panel_body + 28dp 顶角 + 4dp×36dp track 拖手，不使用纯平底色。 */
    skin: Boolean = false,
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
        .background((if (skin) Color.Black else Color(0xFF1A0E06))
            .copy(alpha = (if (skin) 0.45f else 0.22f) * (vis.value * 1.6f).coerceIn(0f, 1f)))
        .iosTap(pressDim = 1f) { dismiss() }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val cap = maxHeight * 0.90f
            // 位移 36 → 44dp，并配一个 0.96 → 1 的缩放（原点在底部中心）。
            // 只平移会让面板读成"一块被推上来的板"；带一点点放大的话，
            // 它是"从下缘长出来的一张纸"—— 这才是 sheet 的物理比喻。
            val enter = with(lden) { (1f - vis.value) * 44.dp.toPx() }
            val sheetMod = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .heightIn(max = cap)
                .imePadding()
                .graphicsLayer {
                    translationY = enter + drag
                    alpha = vis.value
                }
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
            @Composable
            fun ColumnScope.sheetBody() {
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
                ) {
                    if (skin) {
                        Box(Modifier.size(width = 36.dp, height = 4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Dv.track.copy(alpha = 0.55f)))
                    } else SheetGrabber(active = false)
                }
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
                    if (skin) {
                        val closeRes = if (DvTheme.night.value) R.drawable.ic_sub_close_night
                                       else R.drawable.ic_sub_close_day
                        Box(Modifier.size(40.dp).semantics { contentDescription = "关闭" }
                            .iosTap(pressDim = 0.7f, haptic = true, onClick = dismiss),
                            contentAlignment = Alignment.Center) {
                            Image(painterResource(closeRes), contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(24.dp))
                        }
                    } else {
                        DvIconButton(Glyph.Close, "关闭", dismiss, tint = Dv.label2,
                            box = 38.dp, glyphSize = 15.dp, bg = Dv.Surface.raised)
                    }
                }
                Spacer(Modifier.height(2.dp))
                content()
            }
            if (skin) {
                // [第 9 轮 P0-6] 皮肤弹层：根底 skin_panel_body + 28dp 顶角，内容透明
                SkinPageSurface(sheetMod, topCorner = 28.dp) {
                    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) { sheetBody() }
                }
            } else {
                Column(
                    sheetMod
                        // [第 6 轮 P0-4] 原弹层底：夜 panel / 日 #F4EFE9（bg），顶部 1dp track 分割线
                        .background(if (DvTheme.night.value) Dv.panel else Dv.bg)
                        .drawBehind {
                            drawRect(Dv.track, topLeft = Offset.Zero, size = Size(size.width, 1.dp.toPx()))
                        }
                        .padding(bottom = 6.dp),
                ) { sheetBody() }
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
    var pressed by remember { mutableStateOf(false) }
    Column(
        Modifier.weight(1f).heightIn(min = 74.dp)
            // [第 6 轮 P0-4] 平铺方格：无圆角卡片与投影，按下仅换一档 panelTop 底色
            .background(if (pressed) Dv.panelTop else Dv.panelRaised.copy(alpha = 0.55f))
            .iosTap(pressScale = 0.98f, pressDim = 0.6f, haptic = true,
                onPressedChange = { pressed = it }) { onClick() }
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
            // [r171.9.93] 行尾箭头从字体字符 "›" 换成刻印图标，笔画与全界面统一
            GlyphIcon(Glyph.Chevron, Dv.label4, 12.dp)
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
    val tint = if (warn) Dv.red else Dv.label2
    Row(
        Modifier
            .instrumentSurface(
                10.dp,
                base = if (warn) Color(0xF2281410) else Dv.panel.copy(alpha = 0.94f),
                rim = tint.copy(alpha = 0.30f),
            )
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
        val gapL = if (availH < 300.dp) 14.dp else Dv.Space.l
        // [v2.5 规格 §4.3] 空态：stage 纯底 + label2 文案，不加大圆角白卡
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("还没有照片", color = Dv.label2, fontSize = 20.sp,
                fontFamily = Dv.serif, fontWeight = FontWeight.Normal)
            Spacer(Modifier.height(6.dp))
            Text("可导入照片或使用相机拍摄。", color = Dv.label3, fontSize = 13.sp)
            Spacer(Modifier.height(gapL))
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Text("导入照片", color = Dv.label1, fontSize = 14.sp,
                    modifier = Modifier.iosTap(pressScale = 0.96f) { onImport() })
                Text("用相机拍", color = Dv.label1, fontSize = 14.sp,
                    modifier = Modifier.iosTap(pressScale = 0.96f) { onCamera() })
            }
        }
    }
}
