package com.spektra.android

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.media.ExifInterface
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.Deflater

// 第 1 轮裁定 1.b：组合外顶层 val 会在类加载时锁死夜色，改为 getter 随 DvTheme.blend 连续插值。
val Orange get() = Dv.accent

// ===== 导出选项 =====
/**
 * 扩展名 → 标准 MIME。
 *
 * 不能写 `"image/$ext"`：JPEG 会得到 `image/jpg`（标准是 `image/jpeg`），
 * HEIC 得到 `image/heic`（标准是 `image/heif`）。MediaStore 能存下来，
 * 但按 MIME 过滤的相册分组和分享目标识别不到这张图 —— 用户看到的是
 * "导出了，但分享面板里找不到"。
 */
private fun exportMime(ext: String): String = when (ext.lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "heic", "heif" -> "image/heif"
    "tif", "tiff" -> "image/tiff"
    "png" -> "image/png"
    "webp" -> "image/webp"
    else -> "image/$ext"
}

enum class ExportFormat(val label: String, val ext: String) {
    JPEG("JPEG", "jpg"), PNG("PNG", "png"), TIFF("TIFF", "tiff"), UHDR_JPEG("HDR JPEG", "jpg"),
    // [r20] HEIF/HEIC（HEVC 编码）。设备没有 HEVC 编码器时整个选项不出现，
    // 见 HeifExport.available —— 免得点了之后导不出来。
    HEIF("HEIF", "heic"),
}
// r171.9：补全导出色域。四个都在引擎 output_color_space 里支持；
// 非 sRGB 导出会嵌入对应 ICC，相册/修图软件按目标色域解释。
val EXPORT_COLOR_SPACES = listOf("sRGB", "Display P3", "ProPhoto RGB", "Adobe RGB (1998)")
val EXPORT_SIZES = listOf("全尺寸", "2048", "1600", "1280")
// [r40] 档位的真实像素值。`size` 存的是**索引**，旧版直接拿它当长边算，于是选
// 「2048」（索引 1）时面板显示 "1 × 0 · 0.0 MP"；竖幅照片还会把 sourceW 当长边。
val EXPORT_SIZE_PX = listOf(0, 2048, 1600, 1280)   // 0 = 不缩，用工作源本身

// 配方 = 格式+色彩 预设组合
data class Recipe(val name: String, val format: ExportFormat, val color: String, val cctf: Boolean)

val RECIPES = listOf(
    Recipe("JPEG sRGB", ExportFormat.JPEG, "sRGB", true),
    Recipe("JPEG P3", ExportFormat.JPEG, "Display P3", true),
    Recipe("PNG 无损", ExportFormat.PNG, "sRGB", true),
    Recipe("TIFF 16 位", ExportFormat.TIFF, "sRGB", true),
    Recipe("HEIF sRGB", ExportFormat.HEIF, "sRGB", true),
)

// ===== 导出文件名规则（r11 第 4 批）=====
// 与上游 ExportRecipe.swift::NameToken 完全同一组四项：原片名 / 胶片 / 相纸 / 日期。
// 上游 notes.md 的原话是「Four Naming options … user can only choose between these
// four」，并且刻意**不用** printf 式格式串（格式串错了是静默出错）；这里照做：
// 四项开关 + 固定 "_" 连接，至少留一项。
enum class NameToken(val label: String, val hint: String) {
    ORIGINAL("原片名", "源文件名，不含扩展名"),
    FILM("胶片", "当前胶片型号"),
    PRINT("相纸", "当前相纸；直扫底片时为 film-scan"),
    DATE("日期", "冲洗日期 yyyyMMdd"),
}

/**
 * 拼文件名主干（不含扩展名、不含目录）。
 *
 * 某个 token 取值为空就跳过；四项全空则回落原片名 —— 空 stem 会导致反复覆盖
 * 同一个文件，上游同样以原片名为兜底。`/` 与 `:` 一律换成 `-`：文件名不能带
 * 路径分隔符，不管型号名里恰好出现了什么。
 */
fun buildNameStem(tokens: Set<NameToken>, srcName: String, film: String, print: String, date: String): String {
    val parts = listOf(
        NameToken.ORIGINAL to srcName,
        NameToken.FILM to film,
        NameToken.PRINT to print,
        NameToken.DATE to date,
    ).filter { it.first in tokens }.map { it.second.trim() }.filter { it.isNotEmpty() }
    val joined = if (parts.isEmpty()) srcName else parts.joinToString("_")
    return joined.replace("/", "-").replace(":", "-").trim().ifEmpty { "Deyva" }
}

// ===== 冲洗/导出进度 =====
data class ProgressStep(val label: String, var done: Boolean = false, var active: Boolean = false)

// ===== 导出面板 =====
// iOS 分段胶囊：父级用 panel 分组背景，选中项橙色填充（选中态不单靠颜色，仍保留文字与字重）
@Composable
fun SegChip(label: String, sel: Boolean, onClick: () -> Unit) {
    // [第 7 轮 §2] 导出弹层选中态去桃色/橙色：选中 = panelTop 填充 + label 文字 +
    // 1dp track 描边；未选中 = 透明 + label3；橙色只留给读数（accentText）。
    val shape = RoundedCornerShape(0.dp)
    Box(Modifier.iosTap(pressScale = 0.95f, pressDim = 0.85f, haptic = true) { onClick() }
        .clip(shape)
        .background(if (sel) Dv.panelTop else Color.Transparent)
        .border(1.dp, if (sel) Dv.track else Color.Transparent, shape)
        .padding(horizontal = 12.dp, vertical = 7.dp)) {
        Text(label, color = if (sel) Dv.label else Dv.label3, fontSize = 12.sp, maxLines = 1,
             softWrap = false,
             overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
             fontWeight = if (sel) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal)
    }
}

/** 横向滚动区右端渐隐（r22）：划到边缘的内容柔和淡出，而不是被切成半截。 */
private fun Modifier.edgeFade(width: Dp = 22.dp): Modifier = drawWithContent {
    drawContent()
    val fade = width.toPx().coerceAtMost(size.width * 0.4f)
    if (fade <= 0f) return@drawWithContent
    drawRect(
        brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
            colors = listOf(Color.Transparent, Dv.panelRaised),
            startX = size.width - fade, endX = size.width),
        topLeft = Offset(size.width - fade, 0f),
        size = Size(fade, size.height),
    )
}

// ===== 导出面板（r21 重排）=====
// 上一版把 5 个格式塞进一条**横向滚动**的胶囊：JPEG / PNG / TIFF / HDR JPEG / HEIF。
// 窄屏上第 5 个正好被右边缘切掉 —— 用户反馈"导出界面里没看到 HEIF"。藏在滚动条外的
// 选项等于不存在，所以这一版换成 3 列**瓦片网格**：五档一眼全在，每档下面一句实话
// （有损/无损/16 位/增益图/HEVC），选中 = 琥珀细边 + 琥珀字。
//
// 配方原来占"3 行 × 2 列"（约 130dp），压成一行横滑小 chip；省下的高度正好让瓦片长出来。
// 下面的每一行都走 [ExportRow]：左标签固定 44dp，控件从同一条竖线起 —— 五行左边缘对齐。

/** 段落小标题：左中文名（字距拉开），右侧一句等宽读数（可为空）。 */
@Composable
private fun ExportSection(title: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 12.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Dv.label1, fontSize = 13.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        if (trailing != null) Mono(trailing, color = Dv.label3, size = 10f)
    }
}

/** 选项行：左标签固定 44dp，右边控件从同一条竖线开始。 */
@Composable
private fun ExportRow(label: String, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Dv.label3, fontSize = 11.sp, letterSpacing = 0.4.sp,
            modifier = Modifier.width(44.dp))
        content()
    }
}

/** 分段轨：选中项在轨里填琥珀（尺寸 / 色彩 / 存储到 / 格式共用）。 */
@Composable
private fun SegTrack(
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    // [r148.2] 分段轨不再有凹槽。5% 黑在近黑面板上是空的、玻璃内阴影又
    // 在格与格之间压出一道脏边。现在只有一圈 1px 发丝边：它界定的是一组
    // 互斥选项，不是一个"凹进去的容器"。
    // [第 7 轮 §2] 平直轨：只一圈 1dp track 界定互斥组，不再画圆角凹槽。
    Row(modifier
        .clip(RoundedCornerShape(0.dp))
        .background(Color.Transparent)
        .border(1.dp, Dv.track, RoundedCornerShape(0.dp))
        .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

/**
 * 分段格（r22）：比 [SegChip] 多一行 8sp 的副标，用来在格式那一排里说明"怎么编"。
 *
 * 为什么把 5 个格式压成一排：上一版是 3 列瓦片 × 2 行，5 档只能填满 5 格、右下角
 * 空一个洞；而且 81dp 宽的瓦片要放下「增益图 · 高动态」这种 7 字副标，必被裁掉一半
 * （截图里"只显示一部分"就是这个）。现在每格 46dp 宽，只放 2~3 个字的副标，
 * 说明统一收到下面一行 —— 既不再有空洞，也不会截字。
 */
@Composable
private fun SegCell(
    label: String, sub: String, sel: Boolean, enabled: Boolean,
    modifier: Modifier = Modifier, first: Boolean = false, last: Boolean = false,
    onClick: () -> Unit,
) {
    // [r148.2] 格式格重排：这一排 5 格是真机上"显示不全"的那一处。
    //
    // 三个原因叠在一起：① 每格 padding 4+4，实际可用宽度只有 ~62dp；
    // ② 主标 11sp、副标也是 11sp，副标"增益图/半体积"占满整格；③ 文字
    // 没有 softWrap=false，字宽不够时按词折行，再被 maxLines=1 切掉下缘。
    // 现在 padding 收到 2dp、主标 10sp、副标 8.5sp，两行都禁止换行 ——
    // 五格各自居中，最后两格不再贴边。
    // [r148.5] 首末格的选中底色要和分段轨的胶囊端部**同心**。
    //
    // 轨是 `rChip = 100dp` 的真圆角（实际被 coerce 到半高），内缩 2dp；而格子的
    // 选中底色原是 4dp 圆角矩形 → 选中 **JPEG（首格）或 HEIF（末格）** 时，方角顶到
    // 胶囊弧线外面，被 track 的 clip 削掉一角，看起来就是"橙色的边显示不全"。
    // 现在首格左上/左下、末格右上/右下用同一档大圆角（同样会被 coerce 到半高），
    // 与外轨平行；中间格保持 4dp。
    // [第 7 轮 §2] 平直分段格：选中 = panelTop + label + 1dp track，未选中透明 + label3。
    val shape = RoundedCornerShape(0.dp)
    Column(
        modifier.clip(shape)
            .background(if (sel) Dv.panelTop else Color.Transparent)
            .border(1.dp, if (sel) Dv.track else Color.Transparent, shape)
            .iosTap(enabled = enabled, pressScale = 0.95f, pressDim = 0.85f, haptic = true, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            label, maxLines = 1, softWrap = false,
            color = when {
                sel -> Dv.label
                !enabled -> Dv.label4
                else -> Dv.label3
            },
            fontSize = 10.sp,
            fontWeight = if (sel) androidx.compose.ui.text.font.FontWeight.SemiBold
                         else androidx.compose.ui.text.font.FontWeight.Medium,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            sub, maxLines = 1, softWrap = false,
            color = when {
                sel -> Dv.label2
                !enabled -> Dv.label4
                else -> Dv.label3
            },
            fontSize = 8.5.sp,
        )
    }
}

/** 格式的短名：分段轨里一格只有 46dp，写不下 "HDR JPEG"。 */
private fun formatShort(f: ExportFormat): String = when (f) {
    ExportFormat.UHDR_JPEG -> "HDR"
    else -> f.label
}

/** 格式的二字副标（写"怎么编"，不写形容词）。 */
private fun formatSub(f: ExportFormat, heifOk: Boolean): String = when (f) {
    ExportFormat.JPEG -> "通用"
    ExportFormat.PNG -> "无损"
    ExportFormat.TIFF -> "16 位"
    ExportFormat.UHDR_JPEG -> "增益图"
    ExportFormat.HEIF -> if (heifOk) "半体积" else "不支持"
}

/** 选中格式的一句说明 —— 原来那两段条件提示合并成这一行，位置固定、不再跳。 */
private fun formatNote(f: ExportFormat, heifOk: Boolean): String = when (f) {
    ExportFormat.JPEG -> "有损压缩，任何设备都能打开；日常分享用这个。"
    ExportFormat.PNG -> "无损、支持透明，文件较大；需要再修图时用。"
    ExportFormat.TIFF -> "16 位无损，给后期留足余量；单张动辄几十 MB。"
    ExportFormat.UHDR_JPEG -> "8 位主图 + 增益图，扩展高光动态范围；RAW 输入效果更佳。"
    ExportFormat.HEIF -> if (heifOk)
        "HEVC 编码，体积约为 JPEG 的一半；容器不带 ICC，色彩固定 sRGB。"
    else "系统低于 Android 9，或本机没有 HEVC 编码器 —— 这一档不可选。"
}

/** 位深：格式区右上角那句读数（不像"有损/无损"那样和瓦片上的说明重复）。 */
private fun formatDepth(f: ExportFormat): String = when (f) {
    ExportFormat.TIFF -> "16 位"
    ExportFormat.UHDR_JPEG -> "8 位 + 增益图"
    else -> "8 位"
}

@Composable
fun ExportPanel(
    imgName: String, sourceW: Int, sourceH: Int,
    // [r40] 相机原生尺寸（RAW 才有）。工作源小于它时，面板要说明「全尺寸」指的是
    // 工作源 —— 不说清楚，用户会以为导出被偷偷缩了。
    nativeW: Int = 0, nativeH: Int = 0,
    // [r11 第 4 批] 命名 token 的三份取值：原片名 / 当前胶片 / 当前相纸。
    // 日期在面板里取"此刻"（= 冲洗日），所以不放参数。
    srcName: String, filmName: String, printName: String,
    // saveDest: 0=照片 1=文件 2=共享；stem = 命名 token 拼出来的文件名主干
    onExport: (ExportFormat, String, String, Int, Int, String, () -> Unit) -> Unit,
    onClose: () -> Unit,
) {
    var format by remember { mutableStateOf(ExportFormat.JPEG) }
    var size by remember { mutableIntStateOf(0) }      // 全尺寸
    var color by remember { mutableStateOf("sRGB") }
    var quality by remember { mutableIntStateOf(100) }
    var saveDest by remember { mutableIntStateOf(0) }  // 0=照片 1=文件 2=共享
    var showing by remember { mutableStateOf(false) }
    val heifOk = remember { HeifExport.available }
    // 诊断：HEIF 这一项到底为什么可用/不可用。r24 起走 androidx.heifwriter，
    // 不再受 hidden-API 影响；这一行留着是为了区分"系统太老"和"真没有 HEVC 编码器"。
    LaunchedEffect(Unit) {
        Diagnostics.log("heif", "available=$heifOk sdk=${Build.VERSION.SDK_INT} " +
            "provider=androidx quality=${HeifExport.supportsQuality} formats=${ExportFormat.values().size}")
    }
    // 配方是"格式 + 色彩"的快捷组合；HEIF 不可用时那条配方也不出现（点了会导出失败）
    val recipes = remember { RECIPES.filter { it.format != ExportFormat.HEIF || heifOk } }
    // 默认开三项（原片名 + 胶片 + 相纸），日期默认关 —— 与上游 [.originalName,
    // .filmStock, .printStock] 的默认完全一致，不跟着日期把文件名拉长。
    var tokens by remember { mutableStateOf(setOf(NameToken.ORIGINAL, NameToken.FILM, NameToken.PRINT)) }
    val dateStr = remember { SimpleDateFormat("yyyyMMdd", Locale.US).format(Date()) }
    val stem = buildNameStem(tokens, srcName, filmName, printName, dateStr)

    // [r19] PNG / TIFF 是**无损**编码，quality 参数根本没人读 —— 旧版这里照样给一根
    // 滑杆，拖到 30 与拖到 100 导出的字节一模一样，是标准的"摆设控件"。
    val lossless = format == ExportFormat.PNG || format == ExportFormat.TIFF
    // [r20] API 28 的 HeifWriter 没有质量参数（只有 API 29+ 的 Builder 有）。
    val heifFixedQuality = format == ExportFormat.HEIF && !HeifExport.supportsQuality
    // [r40] 按「长边」等比缩放，且横向/纵向照片都成立 —— 与导出时实际用的
    // 缩放算法一致（MainActivity 里按 sizeL.toInt() 缩长边）。
    val sourceLong = maxOf(sourceW, sourceH)
    val targetLong = if (size == 0) sourceLong else minOf(sourceLong, EXPORT_SIZE_PX[size])
    val targetW: Int
    val targetH: Int
    if (sourceW >= sourceH) {
        targetW = targetLong
        targetH = (sourceH.toLong() * targetLong / maxOf(1, sourceW)).toInt()
    } else {
        targetH = targetLong
        targetW = (sourceW.toLong() * targetLong / maxOf(1, sourceH)).toInt()
    }
    val effSize = if (format == ExportFormat.UHDR_JPEG) "全尺寸" else EXPORT_SIZES[size]

    // 结构（r22 / r112）：外层吃满父级高度，**内容滚动、底部按钮钉住**。
    // 上一版把摘要和「导出」一起放进滚动区 —— 面板在矮屏上要滚到底才看得见主按钮，
    // 没滚到就只剩半截，看起来像"没显示完全"。主操作永远不该需要滚动才能找到。
    //
    // [r112] 外面那层不再是一个 620dp 上限的 Material 对话框，而是整屏浮层，
    // 所以这里也从"顶到 620"改成"吃满父级"：滚的只有中间那段，底栏不动。
    // [r115] 这里原来垫了一层不透明的 panelRaised，把外层的玻璃整块盖住了 ——
    // 于是"导出"是全仓最不透的一块面。删掉之后，玻璃才真的透出底下的照片。
    Column(Modifier.fillMaxWidth().fillMaxHeight()) {
    // [r122] 顶栏从"滚动区的第一项"改成**浮层**。
    //
    // r112 起它一直躺在滚动列里，于是往下滑表单时，顶栏会跟着一起滚出去 ——
    // 一页设置滑到「存储到」时就没有标题、没有返回键了。更要紧的是：玻璃
    // 只有在**有内容从它下面经过**时才成立，而它躺在列首时，背后永远是空白。
    //
    // 现在：内容先录成一个采样源，顶栏浮在它上面。滚动时表单从玻璃底下穿过，
    // 这才是用户要的"照应下一层"。
    // [第 7 轮 §2] 平面 header + 滚动内容：返回 + 标题 + 源片尺寸直接排在平底上，
    // 不再叠圆角胶囊导航栏与液态玻璃采样源。
    Column(Modifier.weight(1f).fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(52.dp).padding(horizontal = Dv.Space.gutter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.height(38.dp).padding(end = 10.dp)
                .iosTap(pressScale = 0.94f, pressDim = 0.85f, haptic = true) { onClose() },
                contentAlignment = Alignment.Center) {
                Text("←", color = Dv.label1, fontSize = 20.sp)
            }
            Text("导出", color = Dv.label1, fontSize = 18.sp, fontFamily = Dv.serif,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Normal)
            Spacer(Modifier.weight(1f))
            Mono("源片 $imgName", color = Dv.label3, size = 11f, maxLines = 1)
        }
        // [第 9 轮 P0-1] 固定顶栏与滚动视口物理分离
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {

        // ---------- 配方（一行横滑）----------
        // 五个配方在 289dp 宽里放不下，横滑是必然的 —— 但右端必须**淡出**而不是切一刀，
        // 否则最后一个 chip 看着像"显示不全"（上一版就是这样）。
        Row(Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, top = 9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("配方", color = Dv.label3, fontSize = 11.sp, letterSpacing = 1.2.sp)
            Spacer(Modifier.width(10.dp))
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).edgeFade(20.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                recipes.forEach { r ->
                    val sel = format == r.format && color == r.color
                    val shape = RoundedCornerShape(0.dp)
                    Box(Modifier.clip(shape)
                        .background(if (sel) Dv.panelTop else Color.Transparent)
                        .border(1.dp, if (sel) Dv.track else Color.Transparent, shape)
                        .iosTap(pressScale = 0.95f, pressDim = 0.85f, haptic = true) {
                            format = r.format; color = r.color
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(r.name, color = if (sel) Dv.label else Dv.label3, fontSize = 11.sp,
                            fontWeight = if (sel) androidx.compose.ui.text.font.FontWeight.SemiBold
                                         else androidx.compose.ui.text.font.FontWeight.Normal,
                            maxLines = 1)
                    }
                }
            }
        }

        // ---------- 格式：一条 5 档分段轨 ----------
        ExportSection("格式", formatDepth(format))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            SegTrack(Modifier.fillMaxWidth()) {
                val all = ExportFormat.values()
                all.forEachIndexed { i, f ->
                    SegCell(
                        label = formatShort(f), sub = formatSub(f, heifOk),
                        sel = f == format,
                        enabled = f != ExportFormat.HEIF || heifOk,
                        modifier = Modifier.weight(1f),
                        first = i == 0, last = i == all.lastIndex,
                    ) {
                        format = f
                        // HEIF 只按 sRGB 编码，切过去时把色彩一起归位，
                        // 面板上不留一个"看着选了 P3、其实没生效"的状态
                        if (f == ExportFormat.HEIF) color = "sRGB"
                    }
                }
            }
        }
        // 选中格式的一句说明（固定两行高，切格式时下面不会上下跳）
        Text(formatNote(format, heifOk), color = Dv.label3, fontSize = 11.sp, lineHeight = 13.sp,
            minLines = 2, maxLines = 2,
            modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 6.dp))
        Spacer(Modifier.height(6.dp))
        Hairline(alpha = 0.06f)

        // ---------- 尺寸（HDR JPEG 固定全尺寸，隐藏）----------
        if (format != ExportFormat.UHDR_JPEG) {
            Spacer(Modifier.height(4.dp))
            ExportRow("尺寸") {
                SegTrack { EXPORT_SIZES.forEachIndexed { i, s -> SegChip(s, i == size) { size = i } } }
            }
            Text("$targetW × $targetH · ${"%.1f".format(targetW * targetH / 1e6f)} MP",
                color = Dv.label3, fontSize = 11.sp, fontFamily = Dv.mono,
                modifier = Modifier.padding(start = 60.dp, top = 2.dp))
            if (nativeW > 0 && nativeH > 0 &&
                nativeW.toLong() * nativeH > sourceW.toLong() * sourceH * 105 / 100) {
                Text("相机原生 $nativeW×$nativeH；“全尺寸”= 工作源 $sourceW×$sourceH（本机单块缓冲装不下原生）",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 12.sp,
                    modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 3.dp))
            }
        }
        // ---------- 色彩（HDR JPEG 主图固定 sRGB、HEIF 不带 ICC —— 都只按 sRGB 出字节）----------
        if (format != ExportFormat.UHDR_JPEG && format != ExportFormat.HEIF) {
            ExportRow("色彩") {
                // r171.9.1：四个色域挤在一行时「Adobe RGB (1998)」会被裁成一个字母。
                // 用短名（含义不变：P3 = Display P3，另两个是专有名），四个才放得下。
                SegTrack { EXPORT_COLOR_SPACES.forEach { c ->
                    val short = when (c) {
                        "Display P3" -> "P3"
                        "ProPhoto RGB" -> "ProPhoto"
                        "Adobe RGB (1998)" -> "Adobe"
                        else -> c
                    }
                    SegChip(short, c == color) { color = c }
                } }
            }
        }
        // ---------- 质量 ----------
        if (heifFixedQuality) {
            ExportRow("质量") {
                Spacer(Modifier.weight(1f))
                Text("最高（系统编码器决定）", color = Dv.label2, fontSize = 11.sp)
            }
        } else if (lossless) {
            ExportRow("质量") {
                Spacer(Modifier.weight(1f))
                Text(if (format == ExportFormat.TIFF) "16 位无损" else "无损", color = Dv.label2, fontSize = 11.sp)
            }
        } else {
            ExportRow("质量") {
                Spacer(Modifier.weight(1f))
                // [r122] 原来这里是 `color = Dv.paper` —— 那是一个白色常量，
                // 在米白面板上等于隐形：滑杆右边本该有 0~100 的读数，实际是空的。
                Mono("$quality", color = Dv.label1, size = 13f)
            }
            // [r122] Material Slider → 玻璃读数杆。
            //
            // 上一版是全仓最后一个 Material 控件：一条橙色粗轨 + 橙色方 knob，
            // 和别处刚做好的"凹陷玻璃槽 + 玻璃珠"完全是两种材料。用户那句
            // 「拖动条也要做成液态玻璃、风格要统一」指的就是这里。
            TickerSlider(
                value = quality.toFloat(),
                onValueChange = { quality = it.toInt() },
                onValueChangeFinished = {},
                valueRange = 1f..100f,
                snapStep = 1f, majorStep = 25f,
                reduceMotion = false,
                default = 100f,
                showReset = false,
                modifier = Modifier.padding(start = 60.dp, end = Dv.Space.gutter),
            )
        }

        Spacer(Modifier.height(6.dp))
        Hairline(alpha = 0.06f)

        // ---------- 文件名（命名 token）：四项开关，至少留一项 ----------
        ExportRow("文件名") {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NameToken.values().forEach { t ->
                    val on = t in tokens
                    val shape = RoundedCornerShape(0.dp)
                    Box(
                        Modifier.weight(1f).clip(shape)
                            .background(if (on) Dv.panelTop else Color.Transparent)
                            .border(1.dp, if (on) Dv.track else Color.Transparent, shape)
                            .clickable {
                                // 至少留一项：关到最后一个时不动（与上游 NamingRule.toggle 同规则）
                                tokens = if (on) { if (tokens.size > 1) tokens - t else tokens }
                                         else tokens + t
                            }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(t.label, color = if (on) Dv.label else Dv.label3, fontSize = 11.sp,
                            maxLines = 1,
                            fontWeight = if (on) androidx.compose.ui.text.font.FontWeight.SemiBold
                                         else androidx.compose.ui.text.font.FontWeight.Normal)
                    }
                }
            }
        }
        Text("$stem.${format.ext}", color = Dv.label3, fontSize = 11.sp,
            fontFamily = Dv.mono, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 60.dp, end = Dv.Space.gutter, top = 4.dp))
        // ---------- 存储到 ----------
        ExportRow("存储到") {
            SegTrack {
                SegChip("照片", saveDest == 0) { saveDest = 0 }
                SegChip("文件", saveDest == 1) { saveDest = 1 }
                SegChip("共享", saveDest == 2) { saveDest = 2 }
            }
        }

        }
        }
        }
        // ↑ 滚动区到此为止（内层 Column + 外层 Box + 平面 header Column）
        // ---------- 摘要 + 导出（钉在底部，不随内容滚走）----------
        Box(Modifier.fillMaxWidth().height(1.dp).background(Dv.track))
        Column(Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 10.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${format.label} · $color · $effSize",
                    color = Dv.label2, fontSize = 11.sp, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f))
                Text(
                    when (saveDest) {
                        0 -> "存入「照片」"
                        1 -> "存入「文件」"
                        else -> "打开分享面板"
                    },
                    color = Dv.label3, fontSize = 11.sp, maxLines = 1)
            }
            Spacer(Modifier.height(9.dp))
            // [第 7 轮 §2] 底部主操作 = 主界面导出键同款 skin_export_key 52dp；
            // 分享这一路次操作用 accentText 文字按钮，不再画通栏橙色矩形。
            fun triggerExport() {
                if (showing) return
                showing = true
                onExport(format, color, EXPORT_SIZES[size], quality, saveDest, stem) { showing = false }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) {
                if (saveDest == 2 && !showing) {
                    DvGhostButton("导出并共享") { triggerExport() }
                    Spacer(Modifier.width(14.dp))
                }
                DvPrimaryButton(if (showing) "冲洗中…" else "导出", enabled = !showing,
                    exportStyle = true) { triggerExport() }
            }
        }
    }
}

// ===== 源片 EXIF 继承（r11 第 4 批）=====
/**
 * 从导入的源照片读一份拍摄信息，导出时贴到成片上。
 *
 * **白名单，不整段搬 APP1**：源图的 MakerNote / 内嵌缩略图存的是相对原文件的
 * 偏移，搬进重新编码过的 JPEG 会失效（相册读缩略图花屏）。这里只取那些
 * "相机写了什么"的标签，它们都是自包含值。
 *
 * 读不到就返回空表：`applyExif` 会退回原来的行为（只写成片配方 + 当前时间），
 * 不会因为源文件没有 EXIF（截图、导出的 PNG）而丢导出。
 */
object ExifInherit {
    private val TAGS = listOf(
        // 机身与镜头
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
        // 镜头型号与 ISO 类型在 android.media.ExifInterface 里没有常量（那是
        // androidx.exifinterface 才有的），用标准 EXIF 标签名直接写：能识别就写进
        // 文件，识别不了就被它自己跳过 —— 都是旁路信息，不写也不会让导出失败。
        "LensMake", "LensModel",
        // 曝光三元组与光学
        ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_APERTURE_VALUE,
        ExifInterface.TAG_MAX_APERTURE_VALUE,
        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_SHUTTER_SPEED_VALUE,
        ExifInterface.TAG_EXPOSURE_PROGRAM, ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        "PhotographicSensitivity", "SensitivityType",
        // 老文件的 ISO 存在 ISO tag（37）里；新标叫 PhotographicSensitivity（34855）。
        // 两条都读，写出去哪条能被识别就写哪条 —— 不丢 ISO 就够了。
        ExifInterface.TAG_ISO_SPEED_RATINGS,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_FLASH, ExifInterface.TAG_METERING_MODE,
        ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_LIGHT_SOURCE,
        ExifInterface.TAG_SCENE_CAPTURE_TYPE,
        // 拍摄时刻（含时区偏移）
        ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        // GPS
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_PROCESSING_METHOD,
    )

    fun read(ctx: Context, uri: Uri?): Map<String, String> {
        if (uri == null) return emptyMap()
        return runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                val e = ExifInterface(ins)
                TAGS.mapNotNull { t ->
                    e.getAttribute(t)?.takeIf { it.isNotBlank() }?.let { t to it }
                }.toMap()
            } ?: emptyMap()
        }.getOrDefault(emptyMap())
    }
}

// ===== 真实编码 =====
object Exporter {
    // ---- 色彩配置嵌入（复刻 host/output.cpp make_icc + icc_for）----
    // 标准 Display P3 primaries → XYZ(D50)，行主序，与 host display_p3_space() 一致。
    // 引擎 Android 输出 P3 编码即基于此色域；嵌入 ICC 后相册/系统按 P3 正确解释，预览(sRGB)与导出(P3)各自正确。
    private val displayP3ToXyzD50 = doubleArrayOf(
        0.5151215, 0.2919769, 0.1571045,
        0.2411957, 0.6922455, 0.0665588,
        -0.0010529, 0.0418854, 0.7840729)
    // ProPhoto / Adobe RGB 的 RGB→XYZ(D50)，与 GamutProof 显示变换用同一组原色。
    private val proPhotoToXyzD50 = doubleArrayOf(
        0.7976749, 0.1351917, 0.0313534,
        0.2880402, 0.7118741, 0.0000857,
        0.0000000, 0.0000000, 0.8252100)
    private val adobeRgbToXyzD50 = doubleArrayOf(
        0.5767309, 0.1855540, 0.1881852,
        0.2973769, 0.6273491, 0.0752741,
        0.0270343, 0.0706872, 0.9911085)

    // 返回需嵌入的 ICC；sRGB 省略（系统默认按 sRGB 解释）
    private fun iccFor(colorSpace: String): ByteArray? = when (colorSpace) {
        "Display P3" -> buildIccV2("Display P3", displayP3ToXyzD50)
        "ProPhoto RGB" -> buildIccV2("ProPhoto RGB", proPhotoToXyzD50)
        "Adobe RGB (1998)" -> buildIccV2("Adobe RGB (1998)", adobeRgbToXyzD50)
        else -> null
    }

    private fun buildIccV2(description: String, toXyzD50: DoubleArray): ByteArray {
        fun put32(b: ByteArrayOutputStream, v: Int) {
            b.write((v ushr 24) and 0xFF); b.write((v ushr 16) and 0xFF); b.write((v ushr 8) and 0xFF); b.write(v and 0xFF)
        }
        fun put16(b: ByteArrayOutputStream, v: Int) { b.write((v ushr 8) and 0xFF); b.write(v and 0xFF) }
        fun put15(b: ByteArrayOutputStream, v: Double) { put32(b, Math.round(v * 65536.0).toInt()) }
        data class Tag(val sig: String, val data: ByteArray)
        val tags = ArrayList<Tag>()
        run {   // desc（textDescription，仿 host：ASCII + 空 unicode 段）
            val d = ByteArrayOutputStream()
            d.write("desc".toByteArray()); put32(d, 0)
            put32(d, description.length + 1); d.write(description.toByteArray()); d.write(0)
            put32(d, 0); put32(d, 0)
            put16(d, 0); d.write(0); d.write(ByteArray(67))
            tags.add(Tag("desc", d.toByteArray()))
        }
        run {   // cprt
            val text = "No copyright, use freely"
            val d = ByteArrayOutputStream()
            d.write("text".toByteArray()); put32(d, 0)
            put32(d, text.length + 1); d.write(text.toByteArray()); d.write(0)
            tags.add(Tag("cprt", d.toByteArray()))
        }
        fun xyzTag(x: Double, y: Double, z: Double): ByteArray {
            val d = ByteArrayOutputStream()
            d.write("XYZ ".toByteArray()); put32(d, 0)
            put15(d, x); put15(d, y); put15(d, z)
            return d.toByteArray()
        }
        tags.add(Tag("wtpt", xyzTag(0.9642, 1.0, 0.8249)))
        tags.add(Tag("rXYZ", xyzTag(toXyzD50[0], toXyzD50[3], toXyzD50[6])))
        tags.add(Tag("gXYZ", xyzTag(toXyzD50[1], toXyzD50[4], toXyzD50[7])))
        tags.add(Tag("bXYZ", xyzTag(toXyzD50[2], toXyzD50[5], toXyzD50[8])))
        run {   // rTRC：sRGB transfer 的 encoded→linear 曲线（1024 点），gTRC/bTRC 共享
            val n = 1024
            val d = ByteArrayOutputStream()
            d.write("curv".toByteArray()); put32(d, 0)
            put32(d, n)
            for (i in 0 until n) {
                val lin = srgbDecode(i.toDouble() / (n - 1))
                val v = Math.round(Math.max(0.0, Math.min(1.0, lin)) * 65535.0).toInt()
                put16(d, v)
            }
            tags.add(Tag("rTRC", d.toByteArray()))
        }
        tags.add(Tag("gTRC", ByteArray(0)))
        tags.add(Tag("bTRC", ByteArray(0)))

        val body = ByteArrayOutputStream()
        val places = ArrayList<IntArray>()
        val table = 128 + 4 + tags.size * 12
        var sharedCurve = 0
        for (t in tags) {
            if (t.sig == "gTRC" || t.sig == "bTRC") { places.add(intArrayOf(sharedCurve, t.data.size)); continue }
            val at = table + body.size()
            if (t.sig == "rTRC") sharedCurve = at
            body.write(t.data)
            while (body.size() % 4 != 0) body.write(0)
            places.add(intArrayOf(at, t.data.size))
        }
        val out = ByteArrayOutputStream()
        put32(out, table + body.size())   // size
        put32(out, 0)                      // CMM
        put32(out, 0x02100000)             // v2.1
        out.write("mntrRGB XYZ ".toByteArray())
        put16(out, 2000); put16(out, 1); put16(out, 1); put16(out, 0); put16(out, 0); put16(out, 0)
        out.write("acsp".toByteArray())
        put32(out, 0); put32(out, 0); put32(out, 0); put32(out, 0)
        put32(out, 0); put32(out, 0)
        put32(out, 0)                       // perceptual intent
        put15(out, 0.9642); put15(out, 1.0); put15(out, 0.8249)  // PCS illuminant
        put32(out, 0)                       // creator
        while (out.size() < 128) out.write(0)
        put32(out, tags.size)
        for (i in tags.indices) {
            out.write(tags[i].sig.toByteArray())
            put32(out, places[i][0]); put32(out, places[i][1])
        }
        out.write(body.toByteArray())
        return out.toByteArray()
    }

    private fun srgbDecode(v: Double): Double {
        val max = 0.0031308 * 12.92
        return if (max >= v) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
    }

    /**
     * 去掉 JPEG 里已有的 ICC_PROFILE APP2 段（可能有多段）。
     *
     * r171.9.40：FotoFilm 的宿主输出自带一份 P3 profile，BitmapFactory 解码后
     * Bitmap.compress 又按 colorSpace 写了一份（实测 2524 B），随后 embedIccJpeg
     * 再插我们自己的 520 B —— 两段 APP2 都是 seq=1/count=1，PIL 直接读不到
     * icc_profile。上游只保留一段 display-P3.icc，所以这里先清干净再嵌目标 profile。
     */
    private fun stripIccJpeg(jpeg: ByteArray): ByteArray {
        if (jpeg.size < 4 || (jpeg[0].toInt() and 0xFF) != 0xFF || (jpeg[1].toInt() and 0xFF) != 0xD8) return jpeg
        val out = ByteArrayOutputStream()
        out.write(jpeg, 0, 2)  // SOI
        var i = 2
        while (i + 3 < jpeg.size) {
            if ((jpeg[i].toInt() and 0xFF) != 0xFF) { out.write(jpeg, i, jpeg.size - i); break }
            var j = i + 1
            while (j < jpeg.size && (jpeg[j].toInt() and 0xFF) == 0xFF) j++
            if (j >= jpeg.size) break
            val marker = jpeg[j].toInt() and 0xFF
            if (marker == 0xD8 || marker == 0xD9 || marker == 0x01 || marker in 0xD0..0xD7) {
                out.write(jpeg, i, j - i + 1); i = j + 1; continue
            }
            if (j + 2 >= jpeg.size) break
            val len = ((jpeg[j + 1].toInt() and 0xFF) shl 8) or (jpeg[j + 2].toInt() and 0xFF)
            if (len < 2 || j + 1 + len > jpeg.size) { out.write(jpeg, i, jpeg.size - i); break }
            val end = j + 1 + len
            val isIcc = marker == 0xE2 && end - (j + 3) >= 12 &&
                String(jpeg, j + 3, 11, Charsets.ISO_8859_1) == "ICC_PROFILE"
            if (!isIcc) out.write(jpeg, i, end - i)
            i = end
            if (marker == 0xDA) { if (i < jpeg.size) out.write(jpeg, i, jpeg.size - i); break }
        }
        return out.toByteArray()
    }

    // JPEG 嵌 ICC：APP2 "ICC_PROFILE" 段，插在 SOI(FFD8) 之后；先清掉宿主/压缩带入的旧段
    private fun embedIccJpeg(jpeg: ByteArray, icc: ByteArray): ByteArray {
        val clean = stripIccJpeg(jpeg)
        if (clean.size < 4 || (clean[0].toInt() and 0xFF) != 0xFF || (clean[1].toInt() and 0xFF) != 0xD8) return jpeg
        val payloadLen = 12 + 2 + icc.size   // "ICC_PROFILE\0" + seq + count
        val seg = ByteArrayOutputStream()
        seg.write(0xFF); seg.write(0xE2)
        seg.write((payloadLen + 2) ushr 8); seg.write(payloadLen + 2)  // APP 段长含自身
        seg.write("ICC_PROFILE".toByteArray()); seg.write(0)
        seg.write(1); seg.write(1)            // seq, count
        seg.write(icc)
        return ByteArrayOutputStream().apply {
            write(clean, 0, 2)
            seg.writeTo(this)
            write(clean, 2, clean.size - 2)
        }.toByteArray()
    }

    // PNG 嵌 iCCP：profileName\0 + method(0) + zlib-deflate ICC，插在 IEND 前
    private fun embedIccPng(png: ByteArray, icc: ByteArray): ByteArray {
        val iend = indexOfIEND(png)
        if (iend < 0) return png
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, false)
        val comp = ByteArrayOutputStream()
        deflater.setInput(icc); deflater.finish()
        val buf = ByteArray(256)
        while (!deflater.finished()) { val n = deflater.deflate(buf); comp.write(buf, 0, n) }
        deflater.end()
        val chunk = ByteArrayOutputStream().apply {
            write("ICC".toByteArray()); write(0); write(0)
            comp.writeTo(this)
        }.toByteArray()
        val crc = CRC32().apply { update("iCCP".toByteArray(Charsets.US_ASCII)); update(chunk) }.value
        val header = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(chunk.size); put("iCCP".toByteArray(Charsets.US_ASCII))
        }.array()
        val tail = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(crc.toInt()).array()
        return ByteArrayOutputStream().apply {
            write(png, 0, iend)
            write(header); write(chunk); write(tail)
            write(png, iend, png.size - iend)
        }.toByteArray()
    }

    // 渲染全尺寸结果 -> 编码(带配方元数据) -> 保存。quality 仅 JPEG 有效；PNG/TIFF 无损。
    // metadata：胶片/相纸/曝光/颗粒/光晕/防光晕/冲洗日期 等成片配方详情
    // sourceExif：源照片继承下来的拍摄信息（相机/镜头/曝光/GPS），见 ExifInherit
    // 返回 Pair(是否成功, 实际扩展名)。
    fun encodeAndSave(
        ctx: Context, bmp: Bitmap, format: ExportFormat, colorSpace: String, quality: Int,
        saveToPhotos: Boolean, imgName: String, metadata: String,
        sourceExif: Map<String, String> = emptyMap(),
        frame16: Frame16? = null,
    ): Pair<Boolean, String> {
        var ext = format.ext
        try {
            var bytes: ByteArray? = null
            var streamWriter: ((java.io.OutputStream) -> Boolean)? = null
            when (format) {
                ExportFormat.JPEG -> {
                    val bos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos)
                    var j = bos.toByteArray()
                    iccFor(colorSpace)?.let { j = embedIccJpeg(j, it) }
                    bytes = applyExif(j, metadata, sourceExif, bmp.width, bmp.height)
                }
                ExportFormat.PNG -> {
                    val bos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
                    var p = bos.toByteArray()
                    iccFor(colorSpace)?.let { p = embedIccPng(p, it) }
                    bytes = applyPngText(p, "Deyva", metadata)
                }
                // [r171.13] 16 位 TIFF 以前是**假的**：从 8 bit Bitmap 提升
                // （`r * 257`），只是把 256 个码值拉开成 65536 个空格，
                // 信息量一点没多。渲染结果本来就是 rgba16（Frame16），
                // 只有全尺寸且没被缩放时才用它，才是真正的 16 位无损。
                // [r171.9.107] 改成流式写：不再一次分配 72 MB 整份字节数组。
                ExportFormat.TIFF -> {
                    val f16 = frame16
                    val icc = iccFor(colorSpace)
                    streamWriter = if (f16 != null && f16.w == bmp.width && f16.h == bmp.height) {
                        { os -> tiff16ToStream(f16, icc, os) }
                    } else {
                        { os -> tiff16FromBitmapToStream(bmp, icc, os) }
                    }
                }
                ExportFormat.UHDR_JPEG -> bytes = ByteArray(0) // 不应走到：HDR JPEG 走独立渲染+封装分支
                ExportFormat.HEIF -> bytes = ByteArray(0)      // 不应走到：HEIF 由 HeifExport 编码
            }
            fun writeTo(os: java.io.OutputStream): Boolean {
                val sw = streamWriter
                if (sw != null) return sw(os)
                os.write(bytes!!)
                return true
            }
            val name = "$imgName.$ext"
            if (saveToPhotos) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, exportMime(ext))
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Deyva")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    } else {
                        @Suppress("DEPRECATION")
                        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                        val f = File(dir, "Deyva/$name"); f.parentFile?.mkdirs()
                        put(MediaStore.Images.Media.DATA, f.absolutePath)
                    }
                }
                val resolver = ctx.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false to ext
                // 流打不开就提前返回了，catch 分支管不到 —— 那行 IS_PENDING=1 的占位
                // 会永远留在相册里（别的应用看不见，用户也删不掉），必须自己清掉。
                val wrote = resolver.openOutputStream(uri)?.use { writeTo(it) } ?: false
                if (!wrote) {
                    if (Build.VERSION.SDK_INT >= 29) runCatching { resolver.delete(uri, null, null) }
                    return false to ext
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
            } else {
                val dir = ctx.getExternalFilesDir(null)?.let { File(it, "Deyva") } ?: return false to ext
                dir.mkdirs()
                FileOutputStream(uniqueFile(dir, name, ext)).use { if (!writeTo(it)) return false to ext }
            }
            return true to ext
        } catch (e: Exception) {
            Diagnostics.log("export", "编码/保存失败: ${e.message}")
            return false to ext
        }
    }

    /**
     * 「文件」目录里不静默覆盖同名文件。
     *
     * 命名 token 上线后，同一张照片用同一套设置导出两次会得到同一个名字 ——
     * 直接写就等于把上一张吃掉。有重名就加 _2、_3（上限 999，之后交给系统报错）。
     * 相册那条路由 MediaStore 自己去重，这里不管。
     */
    private fun uniqueFile(dir: File, name: String, ext: String): File {
        var f = File(dir, "$name.$ext")
        var i = 2
        while (f.exists() && i <= 999) { f = File(dir, "${name}_$i.$ext"); i++ }
        return f
    }

    // 供共享导出调用的 TIFF 字节编码（公开包装）
    fun tiffBytes(bmp: Bitmap, bits: Int): ByteArray = tiffEncode(bmp, bits)

    /**
     * 编码成字节、不落盘 —— 「共享」那条路用它。
     *
     * 原来共享分支自己 `bmp.compress` 一遍，于是分享出去的成片既没有 ICC 也没有
     * 任何配方信息：同一个文件走「文件」有、走「共享」没有，纯属两套代码各写一遍。
     * 现在两条路都从这个函数拿字节（HDR JPEG 除外，它的字节由 libultrahdr 生成）。
     */
    fun encodeBytes(
        bmp: Bitmap, format: ExportFormat, colorSpace: String, quality: Int,
        metadata: String, sourceExif: Map<String, String>,
        frame16: Frame16? = null,
    ): ByteArray? = runCatching {
        when (format) {
            ExportFormat.JPEG -> {
                val bos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos)
                var j = bos.toByteArray()
                iccFor(colorSpace)?.let { j = embedIccJpeg(j, it) }
                applyExif(j, metadata, sourceExif, bmp.width, bmp.height)
            }
            ExportFormat.PNG -> {
                val bos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
                var p = bos.toByteArray()
                iccFor(colorSpace)?.let { p = embedIccPng(p, it) }
                applyPngText(p, "Deyva", metadata)
            }
            ExportFormat.TIFF -> {
                val f16 = frame16
                if (f16 != null && f16.w == bmp.width && f16.h == bmp.height)
                    tiffEncode16(f16, iccFor(colorSpace))
                else tiffEncode(bmp, 16, iccFor(colorSpace))
            }
            ExportFormat.UHDR_JPEG -> null      // HDR 的字节不是这里产生的
            ExportFormat.HEIF -> null           // HEIF 的字节由 HeifExport 产生
        }
    }.getOrNull()

    /** 保存任意字节流（如 Ultra HDR JPEG）到照片或文件。 */
    /**
     * 直接把 16 位 TIFF 流进目标（相册 / 文件），不经过内存里的整份字节。
     *
     * 4000×3000 的 16 位 TIFF 是 72 MB：`readBytes()` 一次就把堆吃满，
     * 紧接着 `saveBytes` 还要再拿一份 —— 实测必 OOM。
     */
    fun saveTiff16(ctx: Context, frame: Frame16, saveToPhotos: Boolean, name: String): Boolean =
        saveTiff16Stream(ctx, saveToPhotos, name) { tiff16ToStream(frame, null, it) }

    /** 已做开源色彩/深度虚化后处理时，从 8-bit 成片流式写 16-bit TIFF。 */
    fun saveTiff16FromBitmap(ctx: Context, bmp: Bitmap, saveToPhotos: Boolean, name: String): Boolean =
        saveTiff16Stream(ctx, saveToPhotos, name) { tiff16FromBitmapToStream(bmp, null, it) }

    private fun saveTiff16Stream(
        ctx: Context, saveToPhotos: Boolean, name: String,
        write: (java.io.OutputStream) -> Boolean
    ): Boolean {
        return try {
            if (saveToPhotos) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "$name.tif")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/tiff")
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Deyva")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    } else {
                        @Suppress("DEPRECATION")
                        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                        val f = File(dir, "Deyva/$name.tif"); f.parentFile?.mkdirs()
                        put(MediaStore.Images.Media.DATA, f.absolutePath)
                    }
                }
                val resolver = ctx.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
                val ok = resolver.openOutputStream(uri)?.use { os -> write(os) } ?: false
                if (!ok) {
                    if (Build.VERSION.SDK_INT >= 29) runCatching { resolver.delete(uri, null, null) }
                    return false
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                true
            } else {
                val dir = ctx.getExternalFilesDir(null)?.let { File(it, "Deyva") } ?: return false
                dir.mkdirs()
                FileOutputStream(uniqueFile(dir, name, "tif")).use { os -> write(os) }
                true
            }
        } catch (e: Exception) {
            Diagnostics.log("export", "保存(TIFF16)失败: ${e.message}")
            false
        }
    }

    fun saveBytes(ctx: Context, bytes: ByteArray, ext: String, saveToPhotos: Boolean, name: String): Boolean {
        return try {
            val fname = "$name.$ext"
            if (saveToPhotos) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fname)
                    put(MediaStore.Images.Media.MIME_TYPE, exportMime(ext))
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Deyva")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    } else {
                        @Suppress("DEPRECATION")
                        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                        val f = File(dir, "Deyva/$fname"); f.parentFile?.mkdirs()
                        put(MediaStore.Images.Media.DATA, f.absolutePath)
                    }
                }
                val resolver = ctx.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
                resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: run {
                    if (Build.VERSION.SDK_INT >= 29) runCatching { resolver.delete(uri, null, null) }
                    return false
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                true
            } else {
                val dir = ctx.getExternalFilesDir(null)?.let { File(it, "Deyva") } ?: return false
                dir.mkdirs()
                FileOutputStream(uniqueFile(dir, name, ext)).use { it.write(bytes) }
                true
            }
        } catch (e: Exception) {
            Diagnostics.log("export", "保存(HDR)失败: ${e.message}")
            false
        }
    }

    // 给 JPEG 写入成片元数据（配方详情）+ 继承源片的拍摄信息。
    //
    // 上游的做法是整段 sourceEXIF 交给 ImageIO（`props.exif = sourceEXIF`），
    // EXIF 只是旁路信息，永远不进引擎。Android 这边不能整段搬 APP1：源图的
    // MakerNote 与内嵌缩略图里存的是**相对原文件**的偏移，搬到一个重新编码过的
    // JPEG 里全部失效（相册读缩略图会花屏）。所以按白名单逐条搬标签。
    //
    // 三件事必须按成片改写，不能照抄源片：
    //   Orientation —— 旋转已经在解码时烤进像素（applyExifRotation），再带原值会被转第二次；
    //   PixelX/YDimension —— 成片尺寸可能已缩放；
    //   DateTime —— 文件的写入时间 = 冲洗时间（拍摄时间仍沿用 DateTimeOriginal）。
    private fun applyExif(
        jpeg: ByteArray, metadata: String, source: Map<String, String>, w: Int, h: Int,
    ): ByteArray {
        return runCatching {
            val now = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.CHINA).format(Date())
            val tmp = File.createTempFile("spektra_exif", ".jpg")
            try {
                tmp.writeBytes(jpeg)
                val exif = ExifInterface(tmp)
                // 1) 先继承源片的拍摄信息（相机 / 镜头 / 快门 / 光圈 / ISO / GPS …）
                for ((k, v) in source) runCatching { exif.setAttribute(k, v) }
                // 2) 再写"这张成片是什么"——同名标签以成片为准
                exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Deyva")
                exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, metadata)
                // 源片没有相机信息时才把宿主填进去；有就保留拍摄它的那台相机
                if (source[ExifInterface.TAG_MAKE].isNullOrBlank()) exif.setAttribute(ExifInterface.TAG_MAKE, "Deyva")
                if (source[ExifInterface.TAG_MODEL].isNullOrBlank()) exif.setAttribute(ExifInterface.TAG_MODEL, "胶片模拟冲洗")
                exif.setAttribute(ExifInterface.TAG_ORIENTATION, "1")
                exif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, w.toString())
                exif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, h.toString())
                if (source[ExifInterface.TAG_DATETIME_ORIGINAL].isNullOrBlank()) {
                    exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, now)
                    exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, now)
                }
                exif.setAttribute(ExifInterface.TAG_DATETIME, now)
                exif.saveAttributes()
                tmp.readBytes()
            } finally { tmp.delete() }
        }.getOrElse { jpeg }
    }

    /**
     * 切一段可直接交给 `HeifWriter.addExifData` 的 EXIF 块（`Exif\0\0` + TIFF 头）。
     *
     * 不另写一套 IFD 写入器：把源图缩到 16×16 走一遍普通 JPEG 导出，再把生成文件里
     * 的 APP1 段整段切出来。好处是"成片覆盖源片"（方向/尺寸/时间改写成成片的）、
     * 白名单、GPS 继承 —— 全与 JPEG 那条路共用同一份代码，不会两处各说各话。
     * 传进来的 w/h 是**成片**尺寸，所以 EXIF 里报的是真实像素，不是 16×16。
     */
    fun exifApp1(
        ctx: Context, src: Bitmap, metadata: String,
        sourceExif: Map<String, String>, w: Int, h: Int,
    ): ByteArray? = runCatching {
        val tiny = Bitmap.createScaledBitmap(src, 16, 16, false)
        val bos = ByteArrayOutputStream()
        tiny.compress(Bitmap.CompressFormat.JPEG, 80, bos)
        extractApp1(applyExif(bos.toByteArray(), metadata, sourceExif, w, h))
    }.getOrNull()

    /** 从 JPEG 里取出第一段 APP1（不含 0xFFE1 标记与长度字段）。 */
    private fun extractApp1(j: ByteArray): ByteArray? {
        var i = 2
        while (i + 4 <= j.size) {
            if ((j[i].toInt() and 0xFF) != 0xFF) { i++; continue }
            val m = j[i + 1].toInt() and 0xFF
            if (m == 0xD8 || m == 0x01 || (m in 0xD0..0xD7)) { i += 2; continue }
            if (m == 0xDA) return null            // 到扫描数据了，说明没有 EXIF
            val len = ((j[i + 2].toInt() and 0xFF) shl 8) or (j[i + 3].toInt() and 0xFF)
            if (m == 0xE1 && len > 8) return j.copyOfRange(i + 4, i + 2 + len)
            i += 2 + len
        }
        return null
    }

    // 给 PNG 追加 tEXt 文本块（keyword=Deyva，含成片配方）
    private fun applyPngText(png: ByteArray, keyword: String, text: String): ByteArray {
        return runCatching {
            // 找 IEND chunk（结尾 12 字节：00 00 00 00 49 45 4E 44 AE 42 60 82）
            if (png.size < 8) return png
            val iend = indexOfIEND(png)
            if (iend < 0) return png
            val kw = keyword.toByteArray(Charsets.UTF_8)
            val txt = text.toByteArray(Charsets.UTF_8)
            val chunk = ByteArrayOutputStream().apply {
                write(kw); write(0); write(txt)
            }.toByteArray()
            val crc = CRC32().apply { update("tEXt".toByteArray(Charsets.US_ASCII)); update(chunk) }.value
            val header = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
                putInt(chunk.size); put("tEXt".toByteArray(Charsets.US_ASCII))
            }.array()
            val tail = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(crc.toInt()).array()
            // 在 IEND 前插入 tEXt
            ByteArrayOutputStream().apply {
                write(png, 0, iend)
                write(header); write(chunk); write(tail)
                write(png, iend, png.size - iend)
            }.toByteArray()
        }.getOrElse { png }
    }

    private fun indexOfIEND(png: ByteArray): Int {
        // PNG 由 8 字节签名 + 若干 chunk；IEND 是最后一个 chunk(12 字节)。从尾往前找 49 45 4E 44
        for (i in png.size - 4 downTo 8) {
            if (png[i] == 0x49.toByte() && png[i + 1] == 0x45.toByte() && png[i + 2] == 0x4E.toByte() && png[i + 3] == 0x44.toByte()) {
                return i - 4 // 返回 IEND 数据区前的字节偏移（IEND 的 length 字段起始）
            }
        }
        return -1
    }

    // [r171.13] 真 16 位 TIFF：像素直接取渲染结果的 rgba16，不经 8 bit Bitmap。
    //
    // 引擎吐的 Frame16 就是 rgba16 交错（每像素 4 个 Short，A 在最前），
    // 这里取 RGB 三通道原样写进 TIFF，码值不做任何拉伸 —— 这才是"无损"。
    /**
     * 流式写 16 位 TIFF（r171.9.29c）。
     *
     * `tiffEncode16` 会先 allocate 一整条 72 MB 的字节数组（4000×3000×6），
     * FotoFilm 那条路上此时堆里还压着 rgba16（96 MB）和整帧位图（48 MB），
     * 实测直接 OOM 崩在 `ByteBuffer.allocate`。这里改成边算边写：头部几百字节、
     * 每行 24 KB，峰值内存只剩一个常量。
     */
    fun tiff16ToStream(frame: Frame16, icc: ByteArray?, out: java.io.OutputStream): Boolean {
        val w = frame.w; val h = frame.h
        if (w <= 0 || h <= 0) return false
        val src = frame.px
        if (src.size < w * h * 4) return false
        val spp = 3
        val stripBytes = w * h * spp * 2
        writeTiff16Header(out, w, h, icc, stripBytes)
        val rowBuf = ByteBuffer.allocate(w * spp * 2).order(ByteOrder.LITTLE_ENDIAN)
        var i = 0
        for (y in 0 until h) {
            rowBuf.clear()
            for (x in 0 until w) {
                rowBuf.putShort(src[i]); rowBuf.putShort(src[i + 1]); rowBuf.putShort(src[i + 2])
                i += 4
            }
            out.write(rowBuf.array(), 0, w * spp * 2)
        }
        if (icc != null) out.write(icc)
        out.flush()
        return true
    }

    /**
     * 从已完成后处理的 8-bit 成片流式写 16-bit TIFF。
     * 开源色彩 / 深度虚化只在 8-bit 域实现，此时不能拿原始 Frame16（会整张漏效果），
     * 也不必先在内存里展开 100 MB 的 ShortArray —— 按行带升 16 位直接写盘。
     */
    fun tiff16FromBitmapToStream(bmp: Bitmap, icc: ByteArray?, out: java.io.OutputStream): Boolean {
        val w = bmp.width; val h = bmp.height
        if (w <= 0 || h <= 0) return false
        val spp = 3
        writeTiff16Header(out, w, h, icc, w * h * spp * 2)
        val row = IntArray(w)
        val rowBuf = ByteBuffer.allocate(w * spp * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (y in 0 until h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            rowBuf.clear()
            for (x in 0 until w) {
                val c = row[x]
                rowBuf.putShort((((c shr 16) and 0xFF) * 257).toShort())
                rowBuf.putShort((((c shr 8) and 0xFF) * 257).toShort())
                rowBuf.putShort(((c and 0xFF) * 257).toShort())
            }
            out.write(rowBuf.array(), 0, w * spp * 2)
        }
        if (icc != null) out.write(icc)
        out.flush()
        return true
    }

    private fun writeTiff16Header(out: java.io.OutputStream, w: Int, h: Int, icc: ByteArray?, stripBytes: Int) {
        val spp = 3; val bps = 16
        val nEntries = 13 + (if (icc != null) 1 else 0)
        val ifdOffset = 8
        val bitsOffset = ifdOffset + 2 + 12 * nEntries + 4
        val resOffset = bitsOffset + 6
        val dataOffset = resOffset + 16
        val iccOffset = if (icc != null) dataOffset + stripBytes else 0

        val head = ByteBuffer.allocate(dataOffset).order(ByteOrder.LITTLE_ENDIAN)
        head.put("II".toByteArray()); head.putShort(42); head.putInt(ifdOffset)
        head.putShort(nEntries.toShort())
        fun entry(tag: Int, type: Int, count: Int, value: Int) {
            head.putShort(tag.toShort()); head.putShort(type.toShort()); head.putInt(count)
            val b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            if (type == 3 && count == 1) b.putShort(value.toShort()) else b.putInt(value)
            head.put(b.array())
        }
        entry(256, 4, 1, w); entry(257, 4, 1, h); entry(258, 3, 3, bitsOffset)
        entry(259, 3, 1, 1); entry(262, 3, 1, 2); entry(273, 4, 1, dataOffset)
        entry(277, 3, 1, spp); entry(278, 4, 1, h); entry(279, 4, 1, stripBytes)
        entry(282, 5, 1, resOffset); entry(283, 5, 1, resOffset + 8)
        entry(296, 3, 1, 2); entry(284, 3, 1, 1)
        if (icc != null) entry(34675, 7, icc.size, iccOffset)
        head.putInt(0)
        head.putShort(bps.toShort()); head.putShort(bps.toShort()); head.putShort(bps.toShort())
        head.putInt(72); head.putInt(1); head.putInt(72); head.putInt(1)
        out.write(head.array(), 0, dataOffset)
    }

    private fun tiffEncode16(frame: Frame16, icc: ByteArray? = null): ByteArray {
        val w = frame.w; val h = frame.h
        val spp = 3; val bps = 16; val bytesPerSample = 2
        val stripBytes = w * h * spp * bytesPerSample
        val src = frame.px
        val data = ByteBuffer.allocate(stripBytes).order(ByteOrder.LITTLE_ENDIAN)
        val need = w * h * 4
        if (src.size < need) return tiffEncode(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888), bps, icc)
        var i = 0
        for (p in 0 until w * h) {
            // 布局与 Frame16.convert 一致：每像素 4 个 Short，RGB 在前、A 在最后。
            data.putShort(src[i]); data.putShort(src[i + 1]); data.putShort(src[i + 2])
            i += 4
        }
        val nEntries = 13 + (if (icc != null) 1 else 0)
        val ifdOffset = 8
        val bitsOffset = ifdOffset + 2 + 12 * nEntries + 4
        val resOffset = bitsOffset + 6
        val dataOffset = resOffset + 16
        val iccOffset = if (icc != null) dataOffset + stripBytes else 0
        val total = if (icc != null) iccOffset + icc!!.size else dataOffset + stripBytes
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("II".toByteArray()); buf.putShort(42); buf.putInt(ifdOffset)
        buf.putShort(nEntries.toShort())
        fun entry(tag: Int, type: Int, count: Int, value: Int) {
            buf.putShort(tag.toShort()); buf.putShort(type.toShort()); buf.putInt(count)
            val bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            if (type == 3 && count == 1) { bytes.putShort(value.toShort()); }
            else bytes.putInt(value)
            buf.put(bytes.array())
        }
        entry(256, 4, 1, w)
        entry(257, 4, 1, h)
        entry(258, 3, 3, bitsOffset)
        entry(259, 3, 1, 1)
        entry(262, 3, 1, 2)
        entry(273, 4, 1, dataOffset)
        entry(277, 3, 1, spp)
        entry(278, 4, 1, h)
        entry(279, 4, 1, stripBytes)
        entry(282, 5, 1, resOffset)
        entry(283, 5, 1, resOffset + 8)
        entry(296, 3, 1, 2)
        entry(284, 3, 1, 1)
        if (icc != null) entry(34675, 7, icc.size, iccOffset)
        buf.putInt(0)
        buf.putShort(bps.toShort()); buf.putShort(bps.toShort()); buf.putShort(bps.toShort())
        buf.putInt(72); buf.putInt(1); buf.putInt(72); buf.putInt(1)
        buf.put(data.array())
        if (icc != null) buf.put(icc)
        return buf.array()
    }

    // 手写 TIFF 编码器（uncompressed RGB，16 位深，II little-endian）。icc 非空时写入 InterColorProfile(34675) 标签。
    private fun tiffEncode(bmp: Bitmap, bits: Int, icc: ByteArray? = null): ByteArray {
        val w = bmp.width; val h = bmp.height
        val spp = 3; val bps = bits; val bytesPerSample = bps / 8
        val stripBytes = w * h * spp * bytesPerSample
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val data = ByteBuffer.allocate(stripBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (p in px) {
            val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
            if (bps == 16) {
                data.putShort((r * 257).toShort()); data.putShort((g * 257).toShort()); data.putShort((b * 257).toShort())
            } else {
                data.put(r.toByte()); data.put(g.toByte()); data.put(b.toByte())
            }
        }
        val nEntries = 13 + (if (icc != null) 1 else 0)
        val ifdOffset = 8
        val bitsOffset = ifdOffset + 2 + 12 * nEntries + 4
        val resOffset = bitsOffset + 6
        val dataOffset = resOffset + 16
        val iccOffset = if (icc != null) dataOffset + stripBytes else 0
        val total = if (icc != null) iccOffset + icc!!.size else dataOffset + stripBytes
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("II".toByteArray()); buf.putShort(42); buf.putInt(ifdOffset)
        buf.putShort(nEntries.toShort())
        fun entry(tag: Int, type: Int, count: Int, value: Int) {
            buf.putShort(tag.toShort()); buf.putShort(type.toShort()); buf.putInt(count)
            val bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            if (type == 3 && count == 1) { bytes.putShort(value.toShort()); }
            else bytes.putInt(value)
            buf.put(bytes.array())
        }
        entry(256, 4, 1, w)                       // ImageWidth LONG
        entry(257, 4, 1, h)                       // ImageLength LONG
        entry(258, 3, 3, bitsOffset)              // BitsPerSample SHORT[3]
        entry(259, 3, 1, 1)                       // Compression = none
        entry(262, 3, 1, 2)                       // Photometric = RGB
        entry(273, 4, 1, dataOffset)              // StripOffsets
        entry(277, 3, 1, spp)                     // SamplesPerPixel
        entry(278, 4, 1, h)                       // RowsPerStrip
        entry(279, 4, 1, stripBytes)              // StripByteCounts
        entry(282, 5, 1, resOffset)               // XResolution RATIONAL
        entry(283, 5, 1, resOffset + 8)           // YResolution RATIONAL
        entry(296, 3, 1, 2)                       // ResolutionUnit = inch
        entry(284, 3, 1, 1)                       // PlanarConfig = chunky
        if (icc != null) entry(34675, 7, icc.size, iccOffset)  // InterColorProfile UNDEFINED
        buf.putInt(0)                              // next IFD
        buf.putShort(bps.toShort()); buf.putShort(bps.toShort()); buf.putShort(bps.toShort())  // bits per sample
        // resolution rationals (72/1)
        buf.putInt(72); buf.putInt(1); buf.putInt(72); buf.putInt(1)
        buf.put(data.array())
        if (icc != null) buf.put(icc)
        return buf.array()
    }
}

// ===== 写文件 Uri 辅助（诊断用）=====
fun buildUri(): Uri? = null
