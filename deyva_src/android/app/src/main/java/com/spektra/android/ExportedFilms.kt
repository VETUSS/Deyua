package com.spektra.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 已导出胶片（r50）。
 *
 * 一行一卷，竖向排。点一行展开它的**冲洗数据** —— 胶片、相纸、曝光、颗粒、
 * 光晕、片边、色彩、尺寸、存放位置、时间。这些值在导出那一刻同时写进了
 * EXIF 的 ImageDescription，但那是给别的软件看的；在自家列表里应该一眼能读到。
 *
 * 展开后最下面两枚是这版的重点：取景器 live / 观片台 live。
 */
@Composable
fun ExportedFilmsPage(
    onClose: () -> Unit,
    onOpenLive: (ExportRecord, Int) -> Unit,
    refreshKey: Int = 0,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var records by remember { mutableStateOf<List<ExportRecord>?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<ExportRecord?>(null) }

    LaunchedEffect(refreshKey) {
        records = withContext(Dispatchers.IO) { ExportStore.load(ctx) }
    }

    DvBackHandler { onClose() }

    // [r121] 和相册同一套结构：内容层挂 source，顶栏玻璃浮在内容之上，
    // 于是滚动时记录会从玻璃下面穿过去 —— 玻璃里因此有东西可折射。
    val filmSrc = rememberLiquidSource()
    Box(Modifier.fillMaxSize().background(Dv.root)
        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
        // ① 内容层（不含玻璃）
        Box(Modifier.fillMaxSize().systemBarsPadding()) {
        Box(Modifier.fillMaxSize().liquidSource(filmSrc)) {
            val list = records
            when {
                list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Dv.accent, strokeWidth = 2.dp)
                }
                list.isEmpty() -> EmptyExports()
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = Dv.Space.gutter, end = Dv.Space.gutter,
                        top = 78.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "head") {
                        // [r112] 18sp 粗体标题降级成小标题：顶栏已经写了"已导出胶片"，
                        // 这里再写一遍"冲洗记录"而且更大，等于一屏两个标题。
                        Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 14.dp)) {
                            Text("冲洗记录", color = Dv.label1, fontSize = 19.sp,
                                fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
                            Spacer(Modifier.height(6.dp))
                            Text("点一行展开冲洗数据；展开后可以把这张成片放进取景器或观片台，导出成视频 / 动态照片。",
                                color = Dv.label3, fontSize = 12.sp, lineHeight = 17.sp)
                        }
                    }
                    items(list, key = { it.id }) { rec ->
                        ExportRow(
                            ctx = ctx, rec = rec,
                            expanded = expanded == rec.id,
                            onToggle = { expanded = if (expanded == rec.id) null else rec.id },
                            onOpenLive = { style -> onOpenLive(rec, style) },
                            onDelete = { confirmDelete = rec },
                        )
                    }
                }
            }
        }   // Box(liquidSource)
        // ② 玻璃层
        val n = records?.size
        DvScreenBar("已导出胶片", meta = if (n == null) null else "共 $n 卷",
            liquid = filmSrc, onBack = onClose)
        }   // Box(systemBarsPadding)
    }

    // 删除：只删记录与本地副本，相册里的原片不动 —— 文案必须说清楚
    val del = confirmDelete
    if (del != null) {
        DvSheet("移除记录", meta = del.name.take(14), liquid = filmSrc, onDismiss = { confirmDelete = null }) {
            Text("只会删除 Deyva 里的这条冲洗记录和它的预览副本。系统相册里的成片不会被删除。",
                color = Dv.label2, fontSize = 13.sp, lineHeight = 20.sp,
                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 8.dp))
            Spacer(Modifier.height(4.dp))
            Hairline(alpha = 0.07f)
            ActionRow("移除记录", danger = true) {
                ExportStore.delete(ctx, del.id)
                records = records?.filterNot { it.id == del.id }
                if (expanded == del.id) expanded = null
                confirmDelete = null
            }
            Hairline(alpha = 0.07f)
            ActionRow("取消") { confirmDelete = null }
        }
    }
}

@Composable
private fun EmptyExports() {
    Column(Modifier.fillMaxSize().padding(horizontal = Dv.Space.gutter),
        horizontalAlignment = Alignment.Start, verticalArrangement = Arrangement.Center) {
        Text("00", color = Dv.accent, fontSize = 11.sp, fontFamily = Dv.mono)
        Spacer(Modifier.height(10.dp))
        Text("还没有导出过胶片", color = Dv.label1, fontSize = 24.sp,
            fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp)
        Spacer(Modifier.height(10.dp))
        Text("在暗房冲洗并导出后，成片及其冲洗数据将显示在此处。",
            color = Dv.label3, fontSize = 13.sp, lineHeight = 20.sp)
        Spacer(Modifier.height(14.dp))
        Text("此档案仅记录新导出的成片，历史导出不会自动补录。",
            color = Dv.label3, fontSize = 11.sp, lineHeight = 17.sp)
    }
}

@Composable
private fun ExportRow(
    ctx: Context,
    rec: ExportRecord,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenLive: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    val thumb by produceState<Bitmap?>(null, rec.id) {
        value = withContext(Dispatchers.IO) { ExportStore.thumbOf(rec) }
    }
    // [r114] 记录行从"一条规线分隔的列表项"改成**圆角卡片**。
    // 卡片之间是真的缝（8dp），展开时卡片抬高一级 —— 用户点开的是"这一张"，
    // 不是"这一行"，形状要跟着说这件事。
    Column(Modifier.fillMaxWidth()
        .cardSurface(radius = Dv.rCard,
            // [r148.5] 收起态原来写死 `0xFFF7F3EB` —— 那是**米白纸时代**的"比纸暗一格"。
            // 全套换成黑铝机身之后，这一条成了整页唯一一块米白，而且这块底上写的还是
            // `Dv.label1`（近白）→ 胶片名、时间、尺寸全部隐形，用户只看到一块白板。
            // 现在按机身令牌分两级：收起 = panel，展开 = panelRaised（"点开抬高一级"）。
            fill = if (expanded) Dv.panelRaised else Dv.panel,
            rimTop = 0.10f, rimBottom = 0.02f)) {
        Row(
            Modifier.fillMaxWidth().iosTap(pressDim = 0.62f) { onToggle() }
                .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 缩略图：4:5 的相纸比例，边上一圈极细的暖白，像一张小样
            Box(Modifier.width(66.dp).height(82.dp).clip(RoundedCornerShape(Dv.rTile))
                .background(Dv.root).border(1.dp, Dv.Surface.flat, RoundedCornerShape(Dv.rTile))) {
                val b = thumb
                if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Dv.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(16.dp))
                }
                // 右下角一枚小小的 live 标记：这两张图随时可以"动起来"
                Box(Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .clip(RoundedCornerShape(Dv.rTile)).background(Color.Black.copy(alpha = 0.5f))
                    .padding(horizontal = 4.dp, vertical = 1.dp)) {
                    Text("LIVE", color = Dv.orangeLight, fontSize = 11.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(rec.filmLabel, color = Dv.label1, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(
                    if (rec.mode == "相纸") rec.printLabel else "${rec.printLabel} · ${rec.mode}",
                    color = Dv.label2, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stampOf(rec.ts), color = Dv.label3, fontSize = 11.sp)
                    Text(" · ", color = Dv.label4, fontSize = 11.sp)
                    Text("${rec.width}×${rec.height}", color = Dv.label3, fontSize = 11.sp, fontFamily = Dv.mono)
                    Text(" · ", color = Dv.label4, fontSize = 11.sp)
                    Text(rec.formatLabel, color = Dv.label3, fontSize = 11.sp)
                }
            }
            Spacer(Modifier.width(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (expanded) "收起" else "详情", color = if (expanded) Dv.accent else Dv.label3,
                    fontSize = 11.sp)
                Spacer(Modifier.width(4.dp))
                GlyphIcon(Glyph.Chevron, if (expanded) Dv.accent else Dv.label3, 14.dp,
                    rotation = if (expanded) 180f else 0f)
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                Hairline(alpha = 0.07f)
                Spacer(Modifier.height(10.dp))
                Text("冲洗数据", color = Dv.label3, fontSize = 11.sp, letterSpacing = 1.4.sp,
                    fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                KeyVal("胶片", rec.filmLabel)
                KeyVal("相纸", if (rec.mode == "相纸") rec.printLabel else rec.mode)
                KeyVal("曝光", "%+.2f EV".format(rec.exposureEv))
                KeyVal("颗粒", "%.2f×".format(rec.grain))
                KeyVal("光晕", "%.2f×".format(rec.halation))
                KeyVal("片边", rec.edge)
                KeyVal("色彩", rec.colorSpace)
                KeyVal("尺寸", "${rec.width} × ${rec.height}（%.1f MP）".format(rec.megapixels))
                KeyVal("格式", "${rec.formatLabel} · ${rec.destination}")
                if (rec.shotInfo.isNotBlank()) KeyVal("拍摄", rec.shotInfo)
                KeyVal("文件", rec.name, mono = true, small = true)
                KeyVal("冲洗于", fullStamp(rec.ts))

                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LiveAction(
                        Modifier.weight(1f), Glyph.Frame, "取景器 live",
                        "手持呼吸 · 颗粒 · 曝光泵动", Dv.accent,
                    ) { onOpenLive(LiveFx.VIEWFINDER) }
                    LiveAction(
                        Modifier.weight(1f), Glyph.Lamp, "观片台 live",
                        "灯箱启辉 · 相纸浮出", Dv.blue,
                    ) { onOpenLive(LiveFx.PRINT) }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallAction(Modifier.weight(1f), "分享成片") {
                        shareRecord(ctx, rec)
                    }
                    SmallAction(Modifier.weight(1f), "打开原图") {
                        openRecord(ctx, rec)
                    }
                    SmallAction(Modifier.weight(1f), "移除记录", danger = true) { onDelete() }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun KeyVal(label: String, value: String, mono: Boolean = false, small: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.5.dp)) {
        Text(label, color = Dv.label3, fontSize = 11.sp, modifier = Modifier.width(58.dp))
        Text(
            value,
            color = if (mono) Dv.label2 else Dv.label1,
            fontSize = if (small) 11.sp else 13.sp,
            fontFamily = if (mono) Dv.mono else null,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun LiveAction(
    modifier: Modifier, glyph: Glyph, title: String, sub: String, tint: Color, onClick: () -> Unit,
) {
    Column(
        modifier.clip(RoundedCornerShape(Dv.rTile))
            .background(Brush.verticalGradient(listOf(tint.copy(alpha = 0.20f), tint.copy(alpha = 0.08f))))
            .border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(Dv.rTile))
            .iosTap(pressScale = 0.97f, pressDim = 0.8f, haptic = true) { onClick() }
            .padding(horizontal = 10.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(glyph, tint, 16.dp)
            Spacer(Modifier.width(6.dp))
            Text(title, color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(3.dp))
        Text(sub, color = Dv.label3, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SmallAction(modifier: Modifier, label: String, danger: Boolean = false, onClick: () -> Unit) {
    Box(modifier.height(34.dp).clip(RoundedCornerShape(Dv.rTile))
        // [r122] 白 5.5% → 黑 4.5%：这两个小动作按钮翻亮后是隐形的。
        .background(if (danger) Dv.red.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.045f))
        .iosTap(pressDim = 0.7f) { onClick() }, contentAlignment = Alignment.Center) {
        Text(label, color = if (danger) Dv.red else Dv.label2, fontSize = 11.sp)
    }
}

private fun stampOf(ts: Long): String =
    SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(ts))

private fun fullStamp(ts: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date(ts))

/**
 * 一条记录可以被系统"打开/分享"的那个 uri（[r101]）。
 *
 * 以前这里只有一句 `if (mediaUri 非空) 用它 else FileProvider(viewPath)`，
 * 问题是 FileProvider 的 `file_paths.xml` 只有 cache 和 updates 两个根，
 * 没有 files/exports —— 于是每一条 `mediaUri` 为空的记录 ——
 * 也就是所有"只存到本应用"的导出和全部动态照片 —— 都在 getUriForFile 里抛
 * `Failed to find configured root that contains …/files/exports/xxx_view.jpg`，
 * 而调用点把异常写进诊断日志就完了：屏幕上什么也不发生。用户看到的就是
 * 「分享成片 / 打开原图 只是做了个样子」。
 *
 * 现在三件事一起改：
 *   1. `file_paths.xml` 补上 `files-path exports/`；
 *   2. 两条路都试（相册 uri 可能已经被用户删掉）；
 *   3. 真失败就 Toast 出来 —— 静默失败比没做更糟。
 *
 * 失败返回 null，调用方负责告诉用户。`authority` 走包名前缀，和 Manifest 里那份
 * provider 一致；写死字符串会在改包名时悄悄失效。
 */
private fun recordUri(ctx: Context, rec: ExportRecord): Uri? {
    val candidates = buildList {
        if (rec.mediaUri.isNotBlank()) runCatching { Uri.parse(rec.mediaUri) }.getOrNull()?.let { add(it) }
        if (rec.viewPath.isNotBlank() && File(rec.viewPath).exists()) {
            runCatching {
                androidx.core.content.FileProvider.getUriForFile(
                    ctx, "${ctx.packageName}.fileprovider", File(rec.viewPath))
            }.getOrNull()?.let { add(it) }
        }
    }
    return candidates.firstOrNull()
}

private fun shareRecord(ctx: Context, rec: ExportRecord) {
    val uri = recordUri(ctx, rec)
    if (uri == null) {
        Diagnostics.notice(ctx, "分享失败：成片文件不存在，可能已被清理", "exports")
        return
    }
    runCatching {
        val itn = Intent(Intent.ACTION_SEND).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(itn, "分享成片"))
    }.onFailure {
        Diagnostics.notice(ctx, "分享失败：没有能接收分享的应用", "exports")
    }
}

private fun openRecord(ctx: Context, rec: ExportRecord) {
    val uri = recordUri(ctx, rec)
    if (uri == null) {
        Diagnostics.notice(ctx, "打开失败：成片文件不存在，可能已被清理", "exports")
        return
    }
    runCatching {
        val itn = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(itn)
    }.onFailure {
        Diagnostics.notice(ctx, "打开失败：没有能打开图片的应用", "exports")
    }
}


