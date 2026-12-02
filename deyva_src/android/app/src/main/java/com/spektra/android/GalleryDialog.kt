@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.spektra.android

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.shadow

// ===== 成片相册：只展示本软件冲洗后导出到系统相册(Pictures/Deyva)的成片，
//        全屏大页面，按冲洗时间（日期）分组，符合 iOS 图库风格 =====

data class GalleryPhoto(val uri: Uri, val dateAddedMillis: Long)

// 「仅从 Deyva 移除」的成片：持久化记录其 uri，相册查询时过滤掉（系统相册文件仍保留）
private const val GALLERY_PREFS = "deyva_gallery"
private const val GALLERY_HIDDEN_KEY = "hidden_uris"

private fun loadHidden(ctx: Context): Set<String> =
    ctx.getSharedPreferences(GALLERY_PREFS, Context.MODE_PRIVATE)
        .getStringSet(GALLERY_HIDDEN_KEY, emptySet()) ?: emptySet()

private fun saveHidden(ctx: Context, hidden: Set<String>) {
    ctx.getSharedPreferences(GALLERY_PREFS, Context.MODE_PRIVATE)
        .edit().putStringSet(GALLERY_HIDDEN_KEY, hidden).apply()
}

private fun querySpektraPhotos(ctx: Context, hidden: Set<String> = emptySet()): List<GalleryPhoto> {
    val list = mutableListOf<GalleryPhoto>()
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DATE_ADDED
    )
    // 静态成片在 `Pictures/Deyva`；动态照片改到了 `DCIM/Camera`（相册的动态照片
    // 索引只挂在这个桶上，见 LiveMovie.saveImage 的注释）。两条都要收，否则导出的
    // Live 图在本软件相册里会凭空消失。
    //
    // r148.4：`RELATIVE_PATH` 是 **API 29** 才有的列，而 minSdk 是 24。之前这里
    // 无条件用它拼 selection，Android 7/8/9 上 query() 直接抛
    // "no such column: relative_path"，相册一打开就崩（调用点没有 try/catch）。
    // 老系统只认 DATA（绝对路径），按它做 LIKE 是当年唯一可行的写法。
    val (selection, selectionArgs) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        "(${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? OR " +
            "(${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND " +
            "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?))" to
            arrayOf("Pictures/Deyva/%", "DCIM/Camera/%", "Deyva_Live_%")
    } else {
        @Suppress("DEPRECATION")
        "(${MediaStore.Images.Media.DATA} LIKE ? OR " +
            "(${MediaStore.Images.Media.DATA} LIKE ? AND " +
            "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?))" to
            arrayOf("%/Pictures/Deyva/%", "%/DCIM/Camera/%", "Deyva_Live_%")
    }
    // 兜底：列名/权限因 ROM 而异，查询失败不该把整个相册页一起带崩 —— 给空表，
    // 用户在界面上看到的是"暂无成片"，日志里留一行可查。
    val cursor = runCatching {
        ctx.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection,
            selectionArgs, "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )
    }.onFailure { Diagnostics.log("gallery", "查询相册失败：${it.message}（sdk=${Build.VERSION.SDK_INT}）") }
        .getOrNull()
    cursor?.use { c ->
        val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
        val dateCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
        while (c.moveToNext()) {
            val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(idCol))
            if (uri.toString() in hidden) continue
            list.add(GalleryPhoto(uri, c.getLong(dateCol) * 1000L))
        }
    }
    return list
}

/**
 * 把系统相册里挑出来的图片**复制**进本软件自己的相册：`Pictures/Deyva/导入/`。
 *
 * 为什么拍一份副本而不是直接引用原图：
 *  · 观片台和导出都按 Uri 走，原始 Uri 的读权限只在选图这一次会话内有效，
 *    下次进来就成死链；
 *  · 副本都落在 Pictures/Deyva 下，相册查询（LIKE 'Pictures/Deyva/%'）、
 *    删除、"从 Deyva 移除"、观片台全部沿用同一条路径，不需要第二套逻辑。
 *
 * 只复制字节，不做转码 —— 导入是"拿来看"，不该悄悄改一次画质。
 */
private suspend fun importToAlbum(ctx: Context, uris: List<Uri>): Pair<Int, Int> =
    withContext(Dispatchers.IO) {
        var ok = 0
        var bad = 0
        val resolver = ctx.contentResolver
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        uris.forEachIndexed { i, u ->
            runCatching {
                // mime 有可能拿不到（某些 provider 什么都不报）：再从原文件名猜扩展名，
                // 都猜不到才按 jpg 处理，避免把 HEIC 的字节存成 .jpg
                val mime = resolver.getType(u) ?: "image/jpeg"
                val ext = when {
                    mime.contains("png") -> "png"
                    mime.contains("webp") -> "webp"
                    mime.contains("heic") -> "heic"
                    mime.contains("heif") -> "heif"
                    else -> {
                        val n = rawDisplayName(ctx, u).substringAfterLast('.', "").lowercase()
                        if (n in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "dng")) n else "jpg"
                    }
                }
                val name = "导入_${stamp}_${i + 1}"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "$name.$ext")
                    put(MediaStore.Images.Media.MIME_TYPE, mime)
                    put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Deyva/导入")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    } else {
                        @Suppress("DEPRECATION")
                        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                        val f = File(dir, "Deyva/导入/$name.$ext")
                        f.parentFile?.mkdirs()
                        @Suppress("DEPRECATION")
                        put(MediaStore.Images.Media.DATA, f.absolutePath)
                    }
                }
                val out = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("insert 返回空")
                // 复制失败时先把这条占位删掉：IS_PENDING=1 的行别的应用看不见，
                // 用户也删不掉，攒多了就是一堆永远占着名字的幽灵条目。
                val copied = runCatching {
                    resolver.openInputStream(u)?.use { ins ->
                        resolver.openOutputStream(out)?.use { os -> ins.copyTo(os, 64 * 1024) }
                            ?: error("打不开输出流")
                    } ?: error("打不开源文件")
                }
                if (copied.isFailure) {
                    if (Build.VERSION.SDK_INT >= 29) runCatching { resolver.delete(out, null, null) }
                }
                copied.getOrThrow()
                if (Build.VERSION.SDK_INT >= 29) {
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(out, values, null, null)
                }
                ok++
            }.onFailure {
                bad++
                Diagnostics.log("gallery", "导入失败 ${u}: ${it.message}")
            }
        }
        ok to bad
    }

internal suspend fun loadScaled(ctx: Context, uri: Uri, edge: Int): Bitmap? = withContext(Dispatchers.IO) {    runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            runCatching { ctx.contentResolver.loadThumbnail(uri, android.util.Size(edge, edge), null) }
                .getOrElse { decodeFallback(ctx, uri, edge) }
        } else decodeFallback(ctx, uri, edge)
    }.getOrNull()
}

private fun decodeFallback(ctx: Context, uri: Uri, edge: Int): Bitmap {
    ctx.contentResolver.openInputStream(uri)?.use { ins ->
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(ins, null, opts)
        var s = 1
        while (opts.outWidth / (s * 2) >= edge && opts.outHeight / (s * 2) >= edge) s *= 2
        val o = BitmapFactory.Options().apply { inSampleSize = s }
        ctx.contentResolver.openInputStream(uri)?.use { i2 -> return BitmapFactory.decodeStream(i2, null, o) ?: throw IllegalStateException() }
    }
    throw IllegalStateException("decode failed")
}

private fun sharePhoto(ctx: Context, uri: Uri) {
    val mime = ctx.contentResolver.getType(uri) ?: "image/*"
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { ctx.startActivity(Intent.createChooser(intent, "分享成片")) }
        .onFailure { Diagnostics.notice(ctx, "分享失败：没有能接收分享的应用", "gallery") }
}

// 日期归一化到当天 0 点（毫秒），用于按天分组
private fun dayKey(ts: Long): Long {
    val c = Calendar.getInstance().apply { timeInMillis = ts; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
    return c.timeInMillis
}

// iOS 图库风格的日期头文案：今天 / 昨天 / yyyy年M月d日
private fun dayLabel(ts: Long): String {
    val now = Calendar.getInstance()
    val today = dayKey(now.timeInMillis)
    val yesterday = dayKey(now.timeInMillis) - 24 * 3600 * 1000L
    return when (dayKey(ts)) {
        today -> "今天"
        yesterday -> "昨天"
        else -> SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(Date(ts))
    }
}

// 全屏查看单张时的底栏一格（[r112]）。
//
// 上一版是"玻璃胶囊里三枚 15sp 文字"。玻璃是为了浮在照片上，可这一条本来就不压画面
// （它是独立行），玻璃只是多了一种材质；15sp 又比顶栏标题大，眼睛会先去读按钮。
// 现在是面板色 + 一条 1px 顶线，字 11sp、字距 1.6 —— 和主界面面板里的按键同一档。
@Composable
private fun ViewAction(
    label: String,
    modifier: Modifier = Modifier,
    dot: Boolean = false,
    on: Boolean = false,
    danger: Boolean = false,
    divider: Boolean = false,
    dark: Boolean = false,
    onClick: () -> Unit,
) {
    // [r134] 暗底（全屏看图）下文字换白色系，否则透黑玻璃上深字看不见。
    val inkOn = if (dark) Color(0xFFF2F2EF) else Dv.label1
    val inkOff = if (dark) Color(0xFF9A9A94) else Dv.label2
    val dividerInk = if (dark) Color(0x1AFFFFFF) else Dv.Surface.flat
    Box(
        modifier.height(52.dp)
            .drawBehind {
                if (divider) drawRect(dividerInk,
                    topLeft = Offset(size.width - 1f, 0f), size = Size(1f, size.height))
            }
            .iosTap(pressDim = 0.5f, haptic = true) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dot) {
                Box(Modifier.size(4.dp).background(
                    when {
                        on -> Dv.accent
                        danger -> Dv.red
                        else -> Dv.label3.copy(alpha = 0.5f)
                    }
                ))
                Spacer(Modifier.width(7.dp))
            }
            Text(
                label,
                color = when {
                    danger -> Dv.red
                    on -> inkOn
                    else -> inkOff
                },
                fontSize = 11.sp, letterSpacing = 1.6.sp,
            )
        }
    }
}

@Composable
fun GalleryPage(onClose: () -> Unit, onOpenLightTable: (List<GalleryPhoto>) -> Unit = {}) {
    val ctx = LocalContext.current
    var photos by remember { mutableStateOf<List<GalleryPhoto>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    // 全屏浏览：记的是**序号**而不是那一张的 Uri。
    // [r43.1] 改成序号是因为要支持左右滑动翻页 —— 翻页翻的就是这个序号，
    // 而"当前是哪一张"必须只有一个来源，否则滑到第 3 张时删除键删的还是第 1 张。
    var viewer by remember { mutableStateOf<Int?>(null) }
    var hidden by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmDelete by remember { mutableStateOf<GalleryPhoto?>(null) }
    // 相册 HDR 模拟（可开可关）：开启时把已解码的 SDR 位图按导出 gain map 的
    // 同一条高光曲线提亮。它**不解码文件里的增益图**，也不切换屏幕到 HDR 模式，
    // 所以只是"如果 HDR 屏看到会是什么样"的近似预览，别把它当成 HDR 播放。
    var hdrOn by remember { mutableStateOf(false) }

    // ---------- 导入：从系统相册挑图，复制进 Pictures/Deyva/导入 ----------
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    val importPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(50)
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            val (ok, bad) = importToAlbum(ctx, uris)
            photos = querySpektraPhotos(ctx, hidden)
            importing = false
            if (ok + bad > 0) {
                android.widget.Toast.makeText(
                    ctx,
                    if (bad == 0) "已导入 $ok 张" else "导入 $ok 张，失败 $bad 张",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    LaunchedEffect(Unit) {
        hidden = loadHidden(ctx)
        photos = querySpektraPhotos(ctx, hidden); loaded = true
    }

    // 返回：大图 → 网格 → 退出相册。三级都要自己接住，不能落到 Activity 的默认
    // 行为上（那会直接 finish，桌面见）。
    DvBackHandler {
        if (viewer != null) viewer = null else onClose()
    }

    // [r48] 不再用 Dialog 装相册。
    //
    // Dialog 是**另一个窗口**：侧边手势返回时窗口先被 dismiss，手势还没结束，
    // 剩下那一截就交给了 Activity —— 于是相册关了、app 也跟着退回桌面。改成一个
    // 铺满的普通 Composable，全机只有一个窗口、一个返回派发者，退一层是一层。
    // insets 也从"对话框自己让位"改成自己 systemBarsPadding（主界面是 edge-to-edge）。
    // 铺满的相册不再是独立窗口（Dialog），得自己"占住"触摸：命中测试一旦落在这一层，
    // 下面的编辑器就不在事件路径里了。否则网格空白处的拖动会穿到画面上，
    // 背后的照片跟着缩放/平移，用户在相册里拖半天，回到编辑页发现画面歪了。
    // [r121] 相册自己的背景源。子界面从此也能"照应下一层" —— 顶栏玻璃里
    // 真的能看见缩略图滚过去，不再是一块不透明的白板。
    val galSrc = rememberLiquidSource()
    // [r135] 全屏查看器自己的采样源。查看器整屏是黑底 + 照片，和网格页的
    // 舞台纸色不是同一个背景，所以不能共用 galSrc。
    //
    // r134 试过一次，直接崩在 RenderThread（stack overflow）—— 当时把
    // `liquidSource(viewerSrc)` 套在**包含顶栏**的那个 Box 上，而顶栏的
    // liquidGlass 又引用 viewerSrc：source 录制的子树里含采样它自己的玻璃，
    // 一帧之内无限递归。正确结构和网格页一样：**内容层录进 source，玻璃层当
    // 兄弟节点放在 source 外面**，两者只是屏幕上的叠层关系。
    val viewerSrc = rememberLiquidSource()
    // [r123] 大图查看器整屏是黑的，系统栏不能还挂着舞台纸色。
    //
    // 这里是相册里的全屏看图（不是 LightTablePage）。两个问题同源：Column 用了
    // systemBarsPadding，系统栏那一条露出来的是下面这层 Box 的背景 —— 底色是
    // Dv.root（米白），于是黑画面上永远压着一条米白。所以「背景改黑」和
    // 「系统栏改黑」必须一起做，只做一样，接缝只是换个位置出现。
    //
    // 底部同理：工具条是一颗四角全圆的胶囊（HDR / 分享 / 删除），原先它下面
    // 那条米白的导航条跟它同色，胶囊的下圆角直接糊进色带里，看起来像一条宽
    // 底栏。导航条一起改黑，胶囊才重新"浮"在黑上。
    val viewing = viewer != null
    DvSysBars(statusDark = viewing)
    // [r125] 网格页背景从 Dv.root (#F3EFE7) 改成 Dv.stage (#EDE8DF)。
    // 状态栏被 DvSysBars 统一设成 SysBar.light = #EDE8DF —— 两者差 6 个色阶，
    // 真机上就是横贯屏幕顶部的一条分割线（用户："状态栏和 Logo 那一条中间
    // 有一条线，颜色不一样"）。网格页没有照片铺底，用 stage 还是 root
    // 肉眼没有区别；但和系统栏差这 6 个色阶，一体性就全毁了。
    Box(Modifier.fillMaxSize().background(if (viewing) Color.Black else Dv.stage)
        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
    ) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            // 全屏查看单张成片（左右滑动翻页）
            if (viewer != null) {
                val startPage = (viewer ?: 0).coerceIn(0, (photos.size - 1).coerceAtLeast(0))
                val pager = rememberPagerState(initialPage = startPage) { photos.size }
                val cur = photos.getOrNull(pager.currentPage)

                // [r105] 下滑关闭。
                //
                // 这是 iOS 相册查看器的核心手势，没有它整页只能靠"返回"退出。
                // 难点不在位移，在于**不能抢掉左右翻页**：HorizontalPager 自己也在抢
                // 拖动，而父节点的 pointerInput 在 Main pass 里排在子节点**之后** ——
                // 等轮到它，翻页已经把事件吃掉了。所以这里用 Initial pass（父 → 子）
                // 先看一眼方向，再决定要不要接管：
                //   · 竖向明显占优（超过横向 1.2 倍）且朝下 → 接管并 consume，
                //     pager 在 Main pass 看到已消费就不再翻页；
                //   · 其余情况一律不碰，翻页照旧。
                // 只认向下：向上不该把照片拽走，那更像"翻到头了"。
                //
                // 阈值取 22% 屏高而不是固定 dp：小屏上 200dp 都快过半屏了，大屏上又太短。
                //
                // 位移用普通 state 而不是 Animatable：手势回调是 AwaitPointerEventScope
                // （restricted suspension），里面只能调它自己的挂起函数，Animatable.snapTo
                // 那种普通 suspend 是编译不过的。回弹动画放到 coroutineScope.launch 里跑。
                var dragY by remember { mutableFloatStateOf(0f) }
                Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer {
                            translationY = dragY
                            val p = (dragY / 700f).coerceIn(0f, 1f)
                            val s = 1f - 0.12f * p
                            scaleX = s; scaleY = s
                            alpha = 1f - 0.22f * p
                        }
                        .pointerInput(photos.size) {
                            val slop = viewConfiguration.touchSlop
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                var vertical: Boolean? = null
                                while (true) {
                                    val e = awaitPointerEvent(PointerEventPass.Initial)
                                    val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) break
                                    val dy = ch.position.y - down.position.y
                                    val dx = ch.position.x - down.position.x
                                    if (vertical == null &&
                                        (kotlin.math.abs(dy) > slop || kotlin.math.abs(dx) > slop)
                                    ) {
                                        vertical = dy > 0f &&
                                            kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.2f
                                    }
                                    if (vertical == true) {
                                        ch.consume()
                                        // 反向拖给 1/4 阻尼：拉不动，但手指有反馈
                                        dragY = if (dy > 0f) dy else dy * 0.25f
                                    }
                                }
                                if (vertical == true) {
                                    val start = dragY
                                    // 回弹动画不能在这里跑：AwaitPointerEventScope 是
                                    // restricted suspension，Animatable 那类普通 suspend
                                    // 编译不过。交给页面的作用域，手势协程只管收尾。
                                    if (start > h * 0.22f) {
                                        // 过阈值就真的走。先把它送出去再摘掉 ——
                                        // 直接 viewer = null 是"啪"地消失，没有"离开"的感觉。
                                        scope.launch {
                                            animate(start, h, animationSpec = tween(150, easing = FastOutLinearInEasing)) { v, _ -> dragY = v }
                                            viewer = null
                                            dragY = 0f
                                        }
                                    } else {
                                        scope.launch {
                                            animate(start, 0f, animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { v, _ -> dragY = v }
                                        }
                                    }
                                } else {
                                    dragY = 0f
                                }
                            }
                        }
                ) {
                    // ① 内容层：黑底 + 照片。**这一层里不能有任何 liquidGlass**，
                    //    否则采样源会录到引用它自己的玻璃 → 渲染线程递归爆栈。
                    Box(Modifier.fillMaxSize().liquidSource(viewerSrc)) {
                        HorizontalPager(
                            state = pager,
                            modifier = Modifier.fillMaxSize().background(Color.Black),
                        ) { page ->
                            val p = photos.getOrNull(page)
                            // 每页自己解码：翻回来时不用重算，翻页时相邻页已经备好。
                            // HDR 模拟也在这里做，开关一拨整页重算一遍。
                            val bmp by produceState<Bitmap?>(null, p?.uri, hdrOn) {
                                value = p?.let { ph ->
                                    withContext(Dispatchers.Default) {
                                        loadScaled(ctx, ph.uri, 1600)?.let { b ->
                                            if (hdrOn) runCatching { UltraHdrJpeg.hdrLook(b) }.getOrDefault(b) else b
                                        }
                                    }
                                }
                            }
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                val b = bmp
                                if (b != null) {
                                    // [r135] 背景垫一层"同一张照片的压暗模糊影"。
                                    //
                                    // 全屏看图时 3:2 的胶片必然在上下留黑边，而顶栏/
                                    // 底栏正好压在那条死黑上 —— 玻璃采到的是纯黑，
                                    // 折射、受光、色散全无从谈起，看起来还是一块深色板。
                                    // 垫一层同图之后，玻璃底下就有颜色的明暗可弯折，
                                    // 翻页时能看见光从玻璃下走过去；顺带把两条死黑
                                    // 变成照片的余晖，比纯黑耐看。
                                    //
                                    // 强度：blur 只给 4dp。折射要"看得见"，底下就必须
                                    // 有能对位的硬边（胶片齿孔、窗框、桌面边缘）——
                                    // 抹成均匀色雾之后，玻璃把一块均匀色再弯也还是
                                    // 一块均匀色，看起来就只是"深色板"。压暗 0.26
                                    // 保证它退在后面，不和前景那张清晰照片抢。
                                    Image(b.asImageBitmap(), null,
                                        Modifier.fillMaxSize().blur(4.dp),
                                        contentScale = ContentScale.Crop, alpha = 0.70f)
                                    Box(Modifier.fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.26f)))
                                    Image(b.asImageBitmap(), "成片预览",
                                        Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                                } else CircularProgressIndicator(color = Orange)
                            }
                        }
                    }
                    // ② 玻璃层：顶栏 / 底栏。它们和上面那层是**兄弟节点** ——
                    //    浮在照片之上，采样源里就是照片本身，于是左右翻页、上下
                    //    拖拽时能真的看见光从玻璃底下走过去（真折射，不是半透明色块）。
                    Column(Modifier.fillMaxSize()) {
                        // [r112] 顶栏换成屏级栏，序号也挪到这里 —— 它原来压在返回键右边，
                        // 和"成片"两个字挤在同一行，读起来像标题的一部分。
                        DvScreenBar(
                            "成片",
                            meta = if (photos.isEmpty()) null else "%02d / %02d".format(
                                pager.currentPage + 1, photos.size),
                            liquid = viewerSrc,
                            dark = true,
                            onBack = { viewer = null },
                        )
                        Spacer(Modifier.weight(1f))
                        // [r112] 底栏从"玻璃胶囊 + 三枚 15sp 文字"改成面板色 + 1px 顶线 +
                        // 两枚竖分隔的三段。理由和顶栏一样：玻璃与 15sp 粗体是上一代语言，
                        // 而这三枚按钮旁边就是一张全屏照片，任何"浮"在上面的东西都会抢戏。
                        //
                        // HDR 那一枚前面有一个 4dp 的方块当状态灯：亮起 = 实心白，关 = 灰。
                        // 比 "● HDR 模拟 / ○ HDR 模拟" 这种拿字符当图标的写法稳（不同字体
                        // 下这两个圆点大小不一样，还会被当成句读）。
                        // [r114] 底栏从"贴底通栏 + 1px 顶线"改成**浮起的玻璃胶囊**，
                        // 和主界面那块控制面板同一套几何：左右留缝、大圆角、外投影。
                        // 一张全屏照片下面裱一条通栏，读起来像网页的固定 footer；
                        // 浮起来之后它才像"相册的一张工具卡"。
                        Box(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp)) {
                            Row(Modifier.fillMaxWidth().height(54.dp)
                                // [r135] 底栏和顶栏一样走**真玻璃**：从 viewerSrc 采
                                // 下面的照片，翻页 / 拖拽时照片真的从玻璃底下走过去。
                                // tint 压一点黑，是为了白字在任何亮度的照片上都读得清。
                                // 投影用 ringShadow —— 半透明玻璃套平台阴影会从内部
                                // 透出一圈暗框（就是"选项里那个长方形框框"）。
                                .ringShadow(Dv.rChip, 22.dp)
                                .clip(RoundedCornerShape(Dv.rChip))
                                .liquidGlass(viewerSrc, radius = Dv.rChip, blur = 6.dp,
                                    refractionHeight = 22.dp, refractionAmount = 28.dp,
                                    depthEffect = 1.35f, dispersion = 0.24f,
                                    refractionPad = true, topSheen = 0.22f, cornerGlow = 0.40f,
                                    tint = Color.Black.copy(alpha = 0.34f),
                                    rimTop = 0.24f, rimBottom = 0.08f,
                                    specular = 0.16f, bevel = 0.46f, capRim = 0.54f)) {
                                ViewAction("HDR 模拟", Modifier.weight(1f), dot = true, on = hdrOn, dark = true) {
                                    hdrOn = !hdrOn
                                }
                                ViewAction("分享", Modifier.weight(1f), divider = true, dark = true) {
                                    cur?.let { sharePhoto(ctx, it.uri) }
                                }
                                ViewAction("删除", Modifier.weight(1f), divider = true, danger = true, dark = true) {
                                    confirmDelete = cur
                                }
                            }
                        }
                    }
                }
            } else {
                // 相册网格页
                //
                // [r112] 顶栏换屏级栏；两个动作从"文字胶囊"改成图标 —— 一页里只要有
                // 四种字重（标题、日期、计数、格子上的编号），再加两枚 12.5sp 半粗的字
                // 就会糊成一片。图标在这套界面里已经有明确含义（＋ = 导入，灯 = 观片台）。
                //
                // [r121] 顶栏从「网格上面的一行」改成「浮在网格之上的一层玻璃」。
                //
                // 这是子界面"照应下一层"的唯一办法：玻璃必须**盖在内容上**，才采得到
                // 内容。之前顶栏在 Column 里排在网格之前，它背后永远是纸色 —— 无论
                // 折射参数调到多大，都只是一块白色实心板。
                //
                // 内容用 `contentPadding.top` 而不是外层 padding：padding 在 Grid 外面
                // 的话，滚动时内容会在 Grid 边界被裁掉，永远进不到顶栏下面。
                Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().liquidSource(galSrc)) {
                when {
                    !loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Orange) }
                    photos.isEmpty() -> Column(
                        Modifier.fillMaxSize().padding(top = 68.dp, bottom = 40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // [r112] 空相册要像主界面那个空状态，而不是一句 15sp 的居中黑体。
                        // 一个 1px 框（不是卡片，没有底色）+ 两行字 + 一枚次要按钮。
                        Box(Modifier.size(72.dp).border(1.dp, Dv.Surface.raised),
                            contentAlignment = Alignment.Center) {
                            GlyphIcon(Glyph.Grid, Dv.label3.copy(alpha = 0.6f), 22.dp)
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("相册还是空的", color = Dv.label1, fontSize = 13.sp, letterSpacing = 1.2.sp)
                        Spacer(Modifier.height(7.dp))
                        Text("冲洗导出后的成片会出现在这里；也可以直接导入相册里的照片。",
                            color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                            modifier = Modifier.padding(horizontal = 40.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Spacer(Modifier.height(20.dp))
                        DvGhostButton("导入图片") {
                            importPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    }
                    else -> {
                        // 印样（contact sheet）式的三列网格。
                        //
                        // [r112] 上一版是方格 + 8dp 内边距 + 4dp 缝：格子之间像贴了标签，
                        // 而日期头是 18sp 粗体，比顶栏标题还大 —— 一页里有两套标题层级。
                        // 现在格子改成 4:5（竖幅相纸的比例）、缝收到 2dp（发丝级，格子自己
                        // 贴成一张印样）、日期头降级成"小标题 + 张数 + 一条线"。
                        // 编号写在格子下方的纸边上，和第几张是同一件事 —— 这才是印样。
                        val groups = photos.groupBy { dayKey(it.dateAddedMillis) }
                        val order = remember(photos) {
                            photos.withIndex().associate { it.value.uri.toString() to it.index }
                        }
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = Dv.Space.gutter, end = Dv.Space.gutter,
                                top = 68.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            groups.forEach { (key, list) ->
                                item(key = "h$key", span = { GridItemSpan(maxLineSpan) }) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 12.dp),
                                        verticalAlignment = Alignment.Bottom,
                                    ) {
                                        Text(dayLabel(key), color = Dv.label1,
                                            fontSize = 19.sp, fontWeight = FontWeight.Bold,
                                            letterSpacing = (-0.2).sp)
                                        Spacer(Modifier.width(8.dp))
                                        Text("${list.size}", color = Dv.label3, fontSize = 13.sp,
                                            fontFamily = Dv.mono,
                                            modifier = Modifier.padding(bottom = 2.dp))
                                    }
                                }
                                items(list, key = { it.uri.toString() }) { p ->
                                    val bmp by produceState<Bitmap?>(null, p.uri) { value = loadScaled(ctx, p.uri, 256) }
                                    // [r114] 印样式格：圆角 12dp 的照片 + 右下角一枚半透明
                                    // 编号胶囊。上一代把编号写在照片下方 18dp 的"纸边"上，
                                    // 那个做法属于"接触印样"的语言（照片贴在一张白卡上）；
                                    // 圆角卡片没有纸边，编号就浮在照片上 —— 加一层黑底才读得清。
                                    Box(
                                        Modifier.aspectRatio(0.78f)
                                            .clip(RoundedCornerShape(Dv.rTile))
                                            .background(Dv.panel)
                                            .iosTap(pressScale = 0.96f, pressDim = 0.8f, haptic = true) {
                                                val at = photos.indexOfFirst { it.uri == p.uri }
                                                if (at >= 0) viewer = at
                                            }
                                    ) {
                                        val b = bmp
                                        if (b != null) Image(b.asImageBitmap(), "成片缩略图",
                                            Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator(color = Dv.label3,
                                                strokeWidth = 1.5.dp, modifier = Modifier.size(16.dp))
                                        }
                                        Box(
                                            Modifier.align(Alignment.BottomEnd).padding(6.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.52f))
                                                .padding(horizontal = 7.dp, vertical = 2.dp),
                                        ) {
                                            Text(
                                                "%02d".format((order[p.uri.toString()] ?: 0) + 1),
                                                color = Color.White.copy(alpha = 0.90f), fontSize = 10.5f.sp,
                                                fontFamily = Dv.mono,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                }   // Box(liquidSource)：内容层到此为止，下面画玻璃
                DvScreenBar(
                    "相册",
                    meta = if (loaded) "%d 张".format(photos.size) else null,
                    liquid = galSrc,
                    onBack = { onClose() },
                ) {
                    DvIconButton(
                        Glyph.Plus,
                        if (importing) "正在导入" else "导入照片",
                        box = 40.dp, glyphSize = 19.dp,
                        tint = if (importing) Dv.label4 else Dv.label1,
                        onClick = {
                            if (!importing) importPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                    )
                    if (photos.isNotEmpty()) {
                        DvIconButton(Glyph.Lamp, "观片台", box = 40.dp, glyphSize = 19.dp,
                            tint = Dv.label2, onClick = { onOpenLightTable(photos) })
                    }
                }
                }   // Box(fillMaxSize)：玻璃层也到此为止
            }
        }
    }

    // 删除确认：仅从 Deyva 移除（保留系统相册文件） / 同时删除系统相册（永久删文件）
    //
    // [r112] AlertDialog → 底部表。理由不是审美：AlertDialog 是另一个窗口，圆角、底色、
    // 按钮排版全是 Material 的默认值，在一屏直角界面里弹出来像别的 App。而且它出现在
    // 屏幕中央，拇指够不着 —— 和「更多」那种贴底的表放在一起，两个弹层的操作位置差了
    // 半屏。现在都用 DvSheet，动作是两行整宽，第二个动作标红。
    val del = confirmDelete
    if (del != null) {
        DvSheet("删除成片", liquid = galSrc, onDismiss = { confirmDelete = null }) {
            Text("这张照片也保存在系统相册里，请选择删除方式。", color = Dv.label3,
                fontSize = 12.sp, lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp))
            Spacer(Modifier.height(6.dp))
            Hairline(alpha = 0.06f)
            ActionRow("仅从 Deyva 移除") {
                val h = hidden + del.uri.toString()
                hidden = h; saveHidden(ctx, h)
                confirmDelete = null; viewer = null
                photos = querySpektraPhotos(ctx, h)
            }
            Hairline(alpha = 0.06f)
            ActionRow("同时删除系统相册（永久）", danger = true) {
                runCatching { ctx.contentResolver.delete(del.uri, null, null) }
                val h = hidden - del.uri.toString()
                hidden = h; saveHidden(ctx, h)
                confirmDelete = null; viewer = null
                photos = querySpektraPhotos(ctx, h)
            }
            Hairline(alpha = 0.06f)
            ActionRow("取消") { confirmDelete = null }
        }
    }
}
