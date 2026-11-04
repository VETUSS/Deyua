package com.spektra.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.core.content.FileProvider
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// 全局渲染互斥锁：主预览渲染与缩略图渲染共享同一 Vulkan GPU，
// 必须串行执行，否则并发 setParams/renderToBitmap 会互相抢占导致 10 倍降速
//
// [v0.8.93-r3] 用**可替换**的 ReentrantLock，而不是 `synchronized(obj)`。
// 原因：原生调用一旦卡死（Vulkan 挂起），那个线程会**永久**持有 Java monitor，
// 之后每一次渲染都排在它后面等，界面就只剩一个转圈 —— 这就是用户说的
// "必须退出软件重进"。换成可替换的锁之后，超时可以换一把新锁并重建引擎，
// 卡死的那根线程只会烂在它自己那把旧锁上，不再连累后续渲染。
@Volatile private var renderGate = java.util.concurrent.locks.ReentrantLock()
// 主渲染优先标志：主渲染进行/等待时缩略图让位，避免缩略图占锁饿死主渲染(25s超时)
@Volatile private var mainRenderPending = false
// [r9] 上面这个标志什么时候被置起来的。原来看见 true 就永久让位 —— 一旦某次主渲染
// 超时被打断，那根线程还活着、finally 还没跑到，标志就一直 true，之后**所有**缩略图
// 都立刻"让位"，用户看到的就是"格子全是空白/全是同一张原片"。现在超过 20 s 的
// pending 视为陈旧（那次渲染已经被判定卡死并换过闸门了），缩略图照常渲染。
@Volatile private var mainRenderPendingAt = 0L
// 本次渲染被判定为引擎卡死（超时）：下一次渲染之前要先重建会话/引擎，
// 否则会对着一个永远不返回的 session 干等。
@Volatile private var renderWedged = false
// 分级自救用的"临时关掉"开关。用 volatile 而不是 Compose 状态，是因为它由渲染线程
// 在重试前改写、又被 buildDelta 在渲染线程立刻读回；走快照有可能读到旧值，
// 那二分结论就错了。用户重新打开对应开关时清掉。
@Volatile private var forceNoEdgeText = false
@Volatile private var forceNoOverscan = false

// [v0.8.93-r5] 引擎里**每一个**碰 Vulkan 设备的调用都要串行，不只是 setParams/render：
// `spk_open` 会向引擎共享的缓冲池要内存并建纹理，`spk_session_release` 把内存还回去。
// 缩略图那条路原来是「先 open、再抢锁」，导入是「release 旧会话 + open 新会话」也在锁外，
// 导出更是在裸线程里直接拿主会话渲染 —— 任何一条与渲染线程撞上，就是在同一个池上
// 一边分配一边提交命令。症状恰好是日志里那个样子：**同一组参数这次出图、下次卡死 25 秒**，
// 重建引擎后又能出图（新 device 新池）。所以这里把所有引擎调用都收进闸门。
private fun <T> withEngineGate(timeoutMs: Long, what: String, block: () -> T): T? {
    val gate = renderGate
    val ok = try {
        gate.tryLock(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt(); false
    }
    if (!ok) { Diagnostics.log("render", "闸门占用超过 ${timeoutMs}ms，跳过 $what"); return null }
    return try { block() } finally { gate.unlock() }
}

// [r13] fluidSpec / livelySpec 已抽到 IosUI.kt（连同 iosTap 按压反馈与 Haptics）。
// 拆两条轨的理由：默认 UI 变化要临界阻尼（不过冲），只有手势/位移动画才允许轻微回弹。

// iOS 分段控制（图二参考）：选中段=白底黑字圆角胶囊，未选中=深色圆角灰字；容器深色圆角承载
//
// [r13] 白胶囊改成「滑动」而不是「瞬移」：这是 iOS 分段控制最标志性的一个细节 ——
// 原实现是每段自己背景变白/变透明，切换时是硬切，看起来像网页 tab。
// 现在白底由容器统一 drawBehind 画一块，位置用弹簧追 selected 索引，
// 所以胶囊会从旧段滑到新段（可中断：连点几下会从当前位置继续，不会排队）。
@Composable
fun SegmentedControl(
    selected: Int, options: List<Pair<String, Int>>, onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier, reduceMotion: Boolean = false,
) {
    // iOS 分段控制标准比例：整高约 32dp，文字 13sp 常规、选中 semibold，胶囊白底/未选中深色灰字
    val idx = options.indexOfFirst { it.second == selected }.coerceAtLeast(0)
    val pos by animateFloatAsState(idx.toFloat(), livelySpec(reduceMotion), label = "segPill")
    val d = LocalDensity.current
    val padPx = with(d) { 2.dp.toPx() }
    val radiusPx = with(d) { 7.dp.toPx() }
    var boxW by remember { mutableIntStateOf(0) }
    var boxH by remember { mutableIntStateOf(0) }
    Row(
        modifier.clip(RoundedCornerShape(9.dp)).background(Ios.panelRaised)
            .onSizeChanged { boxW = it.width; boxH = it.height }
            .drawBehind {
                if (boxW <= 0 || options.isEmpty()) return@drawBehind
                val itemW = (boxW - 2 * padPx) / options.size
                val x = padPx + itemW * pos.coerceIn(0f, options.lastIndex.toFloat())
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(x, padPx),
                    size = Size(itemW, boxH - 2 * padPx),
                    cornerRadius = CornerRadius(radiusPx),
                )
            }
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEach { (label, value) ->
            val sel = value == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                    .iosTap(pressDim = 0.6f, haptic = true) { onSelect(value) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(label, color = if (sel) Color.Black else Ios.label2,
                     fontSize = 13.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

data class Variant(val id: String, val label: String)
data class StockGroup(val name: String, val variants: List<Variant>)

// 第二层=品牌/系列，第三层=具体型号。数据全部来自开源 profiles/engine/resources/profiles/*.json（28 个文件）。
val FILM_GROUPS = listOf(
    StockGroup("Kodak 彩色负片", listOf(
        Variant("kodak_portra_400", "Portra 400"),
        Variant("kodak_portra_800", "Portra 800"),
        Variant("kodak_portra_800_push1", "Portra 800 · Push 1 增感"),
        Variant("kodak_portra_800_push2", "Portra 800 · Push 2 增感"),
        Variant("kodak_portra_160", "Portra 160"),
        Variant("kodak_gold_200", "Gold 200"),
        Variant("kodak_ektar_100", "Ektar 100"),
        Variant("kodak_ultramax_400", "Ultramax 400"),
        Variant("kodak_verita_200d", "Verita 200D"),
    )),
    StockGroup("Kodak 电影卷 Vision3", listOf(
        Variant("kodak_vision3_50d", "Vision3 50D"),
        Variant("kodak_vision3_200t", "Vision3 200T"),
        Variant("kodak_vision3_250d", "Vision3 250D"),
        Variant("kodak_vision3_500t", "Vision3 500T"),
    )),
    StockGroup("Kodak 反转片", listOf(
        Variant("kodak_ektachrome_100", "Ektachrome 100"),
        Variant("kodak_kodachrome_64", "Kodachrome 64"),
    )),
    StockGroup("Fujifilm 彩色负片", listOf(
        Variant("fujifilm_pro_400h", "Pro 400H"),
        Variant("fujifilm_xtra_400", "X-Tra 400"),
        Variant("fujifilm_c200", "C200"),
    )),
    StockGroup("Fujifilm 反转片", listOf(
        Variant("fujifilm_velvia_100", "Velvia 100"),
        Variant("fujifilm_provia_100f", "Provia 100F"),
    )),
    StockGroup("CineStill 去碳层", listOf(
        Variant("cinestill_50d", "CineStill 50D"),
        Variant("cinestill_800t", "CineStill 800T"),
    )),
    StockGroup("黑白银盐胶片", listOf(
        Variant("fujifilm_neopan_acros_100_ii", "Neopan Acros 100 II"),
        Variant("ilford_hp5_plus_400", "HP5 Plus 400"),
        Variant("kodak_tmax_100", "T-Max 100"),
        Variant("kodak_tri_x_400", "Tri-X 400"),
    )),
)
val PRINT_GROUPS = listOf(
    StockGroup("Kodak Endura 相纸", listOf(
        Variant("kodak_portra_endura", "Portra Endura"),
        Variant("kodak_supra_endura", "Supra Endura"),
        Variant("kodak_ultra_endura", "Ultra Endura"),
        Variant("kodak_endura_premier", "Endura Premier"),
        Variant("kodak_ektacolor_edge", "Ektacolor Edge"),
    )),
    StockGroup("Fujifilm 相纸", listOf(
        Variant("fujifilm_crystal_archive_typeii", "Crystal Archive II"),
    )),
    StockGroup("Kodak Vision 印片", listOf(
        Variant("kodak_2383", "Vision 2383"),
        Variant("kodak_2393", "Vision Premier 2393"),
    )),
    StockGroup("黑白银盐相纸", listOf(
        Variant("ilford_multigrade_iv_rc", "Multigrade IV RC"),
    )),
)
val FILM_VARIANTS: List<Variant> = FILM_GROUPS.flatMap { it.variants }
val PRINT_VARIANTS: List<Variant> = PRINT_GROUPS.flatMap { it.variants }
val ALL_VARIANTS: List<Variant> = FILM_VARIANTS + PRINT_VARIANTS

val FORMATS = listOf("110 13×17", "APS 16.7×22", "135 24×32", "120 56×75")
val FORMAT_MM = listOf(17f, 22f, 32f, 75f)

// 常见 RAW 扩展名：命中则走引擎 LibRaw 解码，否则走 BitmapFactory 栅格解码
private val RAW_EXTS = listOf("dng", "cr2", "cr3", "nef", "arw", "raf", "orf", "rw2", "pef", "srf", "x3f", "iiq", "3fr", "fff", "mef", "mos")

class MainActivity : ComponentActivity() {
    private val pendingImport = mutableStateOf<Uri?>(null)
    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        pendingImport.value = uri
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Diagnostics.init(applicationContext) // 持久化诊断日志：崩溃后保留上次会话日志
        setContent {
            SpektraScreen(
                onPickPhoto = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                pendingImport = pendingImport,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpektraScreen(onPickPhoto: () -> Unit, pendingImport: MutableState<Uri?>) {
    val ctx = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var engine by remember { mutableStateOf<SpektraEngine?>(null) }
    var engineError by remember { mutableStateOf<String?>(null) }

    var filmVariant by remember { mutableStateOf("kodak_portra_400") }
    var printVariant by remember { mutableStateOf("kodak_portra_endura") }
    var formatIdx by remember { mutableIntStateOf(2) }
    var exposureEv by remember { mutableFloatStateOf(0f) }
    var halationAmount by remember { mutableFloatStateOf(1f) }
    var grainAmount by remember { mutableFloatStateOf(1f) }
    var antihalationRemoved by remember { mutableStateOf(false) }
    // 片边（overscan，RFC-032）：引擎真实片边，参数 schema 已原生支持
    var overscanActive by remember { mutableStateOf(false) }
    var overscanFormat by remember { mutableStateOf("135") }
    var overscanMode by remember { mutableStateOf("strip") }
    var overscanFog by remember { mutableFloatStateOf(1f) }
    var overscanLeaks by remember { mutableFloatStateOf(0f) }
    var overscanGate by remember { mutableStateOf("auto") }
    var overscanHoles by remember { mutableStateOf("white") }
    var overscanCarrier by remember { mutableStateOf("none") }
    // 片边上是否印字（胶片厂商的边码）。留个开关：
    // ① 有人就喜欢只有边、没有字；② 排查时可一键回到"完全不印字"的行为对照。
    var overscanEdgeText by remember { mutableStateOf(true) }
    var overscanCameraSeed by remember { mutableIntStateOf(1) }
    var overscanFrameSeed by remember { mutableIntStateOf(1) }
    // 日期后背（RFC-031）：相机在底片上烧的日期/拍摄数据。与片边同属"拍摄层"
    // （SHOOT，非 live），改一次就要重冲一次负片。
    var dateBack by remember { mutableStateOf(DateBackCfg()) }
    // 照片的拍摄日 [年, 月, 日]（EXIF DateTimeOriginal）；没有 EXIF 时用当天，
    // 与相机日期后背没设时间就跑一样。
    var photoDate by remember { mutableStateOf<IntArray?>(null) }
    // 拍摄数据行（RFC-033）：`1/250 F5.6 A +0.3 24mm`，style=data 时印这一行。
    var photoDataLine by remember { mutableStateOf("") }
    var renderTick by remember { mutableIntStateOf(0) }
    var section by remember { mutableIntStateOf(0) }   // 0=胶片 1=相纸
    var thumbReq by remember { mutableIntStateOf(0) }  // 缩略图渲染请求版本号，用于取消过期的缩略图渲染

    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var photoBmp by remember { mutableStateOf<Bitmap?>(null) }
    var photoData by remember { mutableStateOf<Triple<FloatArray, Int, Int>?>(null) }
    var thumbSrc by remember { mutableStateOf<Triple<FloatArray, Int, Int>?>(null) } // 缩略图专用小尺寸源（长边 ThumbStore.SRC_EDGE），避免每次拿全尺寸 float 渲染
    var thumbCache by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    // [r9] 当前照片的指纹：磁盘缩略图按它分文件名，换照片即失效，同一张照片重开 App 直接命中
    var thumbPhotoKey by remember { mutableStateOf("") }
    var session by remember { mutableLongStateOf(0L) }
    var sourceW by remember { mutableIntStateOf(0) }
    var sourceH by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var showLog by remember { mutableStateOf(false) }
    var showGallery by remember { mutableStateOf(false) }
    // ===== 配方持久化（r11，第 0 批）=====
    // 原来只有一个 savedRecipe 内存字符串（写完无人读、杀进程即失），现在落盘到
    // filesDir/recipes.json，列表可应用/改名/删除。
    var recipes by remember { mutableStateOf<List<RecipeStore.Recipe>>(emptyList()) }
    var showSaveRecipe by remember { mutableStateOf(false) }
    var showRecipeList by remember { mutableStateOf(false) }
    var recipeRenameTarget by remember { mutableStateOf<RecipeStore.Recipe?>(null) }

    // ===== 暗房放大机（r11，第 1 批）=====
    // 真实暗房里，同一张底片用不同相纸、不同放大机滤色片，颜色差很多 —— 这是胶片
    // 模拟最有质感的一段。这 4 个都是 PRINT 层的 live 字段（params.cpp:36-38 的
    // 「不需要重建管线」判定），滑杆拖动不会重冲负片，只会重印相纸。
    // 默认值必须与引擎默认一致（print_exposure=1、滤片=0、预闪=0），否则一进 App
    // 就把现有出片效果改了。
    var printExposure by remember { mutableFloatStateOf(1f) }
    var yFilterShift by remember { mutableFloatStateOf(0f) }
    var mFilterShift by remember { mutableFloatStateOf(0f) }
    var preflashExposure by remember { mutableFloatStateOf(0f) }
    // ===== 相机侧（r11，第 1 批）=====
    // camera_filter 是 SHOOT 非 live：改一次会重冲负片（慢），所以 UI 用下拉，
    // 不做滑杆；默认 ""（无滤镜）与引擎一致。
    var cameraFilter by remember { mutableStateOf("") }
    var autoExposureMethod by remember { mutableStateOf("center_weighted") }
    var lensBlurUm by remember { mutableFloatStateOf(0f) }
    // ===== 胶片细节强度（r11，第 1 批）=====
    // 引擎默认 dir_couplers.active=true / glare.active=true / 各自 amount=1.0 /
    // halation.scatter_amount=1.0（params.hpp）。默认取 1.0 与原行为完全一致。
    var glareAmount by remember { mutableFloatStateOf(1f) }
    var dirCouplersAmount by remember { mutableFloatStateOf(1f) }
    var halationScatter by remember { mutableFloatStateOf(1f) }
    // ===== 几何：旋转 / 90°转 / 翻转 / 裁剪（r11，第 2 批）=====
    // 片边开启时全部锁住（上游 CropSection / RFC-032 §17.5：画面按片门比例装框，
    // 裁剪被片边占用）。这样可以保证绝不会破坏 r8 修好的片门画面。
    var rotationDeg by remember { mutableFloatStateOf(0f) }
    var quarterTurns by remember { mutableIntStateOf(0) }
    var flipH by remember { mutableStateOf(false) }
    var flipV by remember { mutableStateOf(false) }
    var cropRatioIdx by remember { mutableIntStateOf(0) }   // 0 = 原始（不裁）
    // ===== 片边 / 日期补全（r11，第 3 批）=====
    var overscanFNumber by remember { mutableFloatStateOf(0f) }      // 0 = 不印光圈
    var overscanFrameNumber by remember { mutableIntStateOf(0) }     // 0 = 用随机种子（引擎语义）
    // 日期距画框边缘的距离（mm，仅 placement=frame 有效）。**默认必须等于引擎默认值**
    // 3.0 / 2.4（params.hpp:237），否则一传 0 就把日期贴到边角上，等于改变了现有出片。
    var dateInsetX by remember { mutableFloatStateOf(3f) }
    var dateInsetY by remember { mutableFloatStateOf(2.4f) }
    // ===== 输出模式（r11，第 4 批）=====
    // scan_film = 跳过相纸直接看底片（上游的 No Print Profile，带橙色 mask）。
    var scanFilm by remember { mutableStateOf(false) }
    // 导出用的源片信息：命名 token 的「原片名」，以及导出时继承 EXIF 的来源。
    // 不给源片留下引用就只能瞎编文件名、也拿不到相机/镜头/曝光 —— 这两项都在导入时记一次。
    var srcName by remember { mutableStateOf("IMG") }
    var srcUri by remember { mutableStateOf<android.net.Uri?>(null) }

    // [r11·第0批] 上一次成功渲染用的 delta。用它判断「这次是不是只改了 PRINT 层」：
    // 是则走 spk_reprint 复用负片缓存（免重冲，切相纸从数秒降到毫秒级）。
    // 用 AtomicReference 而不是 Compose 状态：它由渲染线程写、渲染线程读，
    // 不该触发重组。
    val lastRenderedDelta = remember { java.util.concurrent.atomic.AtomicReference<String?>(null) }
    var showExport by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var exportInfo by remember { mutableStateOf("") }
    var exportOk by remember { mutableStateOf<Boolean?>(null) }

    // 预览缩放/平移用 Animatable：手势期间 snapTo 保证 1:1 直接跟随手指，
    // 双击用弹簧动画（可随时被下一次手势打断，从当前值继续）
    val scaleAnim = remember { Animatable(1f) }
    val panAnim = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val animScope = rememberCoroutineScope()
    // 预览区域尺寸（用于把平移限制在照片边界内，放大后不会拖出黑边/背景）
    var prevW by remember { mutableStateOf(0) }
    var prevH by remember { mutableStateOf(0) }
    var showOriginal by remember { mutableStateOf(false) }
    // 预览 HDR 开关（默认关）：开启后在预览上叠加高光恢复，直接验证 HDR 输出
    var previewHdr by remember { mutableStateOf(false) }
    var hdrPreviewBmp by remember { mutableStateOf<Bitmap?>(null) }
    // 系统"减少动态"（animator_duration_scale=0）时所有动画降级为瞬时
    val reduceMotion = remember {
        runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) <= 0f }.getOrDefault(false)
    }

    var progress by remember { mutableStateOf(listOf(
        ProgressStep("解码"), ProgressStep("胶片"), ProgressStep("印放"), ProgressStep("扫描"), ProgressStep("存储"))) }

    // 当前照片是否 RAW（决定引擎 input_color_space：RAW→线性 ProPhoto，栅格→sRGB）
    var photoIsRaw by remember { mutableStateOf(false) }

    fun setStep(i: Int, done: Boolean, active: Boolean) {
        mainHandler.post { progress = progress.mapIndexed { j, s -> if (j == i) s.copy(done = done, active = active) else s.copy(active = false) } }
    }

    // [r9] 缩略图那一支也要的那几行"照片是什么颜色、按什么片幅处理"：和 buildDelta 的一段完全同源，
    // 否则缩略图会被引擎按默认（线性 ProPhoto）解释 sRGB 照片 —— 全部发灰，看不出各胶片的差别。
    fun inputDelta(): String {
        val inCs = if (photoIsRaw) "ProPhoto RGB" else "sRGB"
        return "\"input_color_space\":\"$inCs\",\"input_cctf_decoding\":${!photoIsRaw}," +
               "\"output_color_space\":\"sRGB\",\"film_format_mm\":${FORMAT_MM[formatIdx]},"
    }
    fun buildDelta(): String = buildString {
        append("{\"film_stock\":\"${filmVariant}\",\"print_stock\":\"${printVariant}\",")
        append("\"exposure_compensation_ev\":${exposureEv},")
        // —— 相机侧（r11 第 1 批）——
        // camera_filter 为空 = 不装滤色片（引擎认 ""）。它会重塑"照片由什么光组成"，
        // 但片边/雾/日期后背不过镜头，所以只影响画面。
        // auto_exposure_method 只影响下面 solve("exposure") 的测光结果；默认值与引擎
        // 默认一致（center_weighted），不动它时出片不变。
        append("\"camera_filter\":\"${cameraFilter}\",")
        append("\"auto_exposure_method\":\"${autoExposureMethod}\",")
        append("\"lens_blur_um\":${lensBlurUm},")
        append("\"film_format_mm\":${FORMAT_MM[formatIdx]},")
        // 色彩空间匹配：栅格照片是 sRGB 编码值(byte/255f)，引擎 input_cctf_decoding 需开，先线性化再配光，
        // 否则把编码值当线性会整体偏暗；RAW 解码输出已是线性 ProPhoto，input_cctf_decoding 保持 false。
        // input 对齐来源，output 固定 sRGB(预览 bitmap 默认 sRGB)。
        val inCs = if (photoIsRaw) "ProPhoto RGB" else "sRGB"
        append("\"input_color_space\":\"$inCs\",\"input_cctf_decoding\":${!photoIsRaw},")
        append("\"output_color_space\":\"sRGB\",")
        // 光晕完全对齐开源原版：halation_active 默认 true、boost_ev 默认 0，
        // per-stock 强度由引擎 apply_halation_preset 按 profile 的 antihalation(strong/weak) 自动设置
        append("\"halation_active\":true,\"halation_boost_ev\":0.0,")
        append("\"antihalation_removed\":$antihalationRemoved,")
        append("\"halation_amount\":$halationAmount,")
        // 去碳层胶片(CineStill: antihalation=no → back_reflection=true)会触发引擎未移植到
        // Android 的 spk_highlight_headroom kernel。headroom_ev=0 使其跳过该节点，
        // 去碳层红光晕散射其余部分不受影响。
        if (filmVariant.startsWith("cinestill_")) append("\"halation_headroom_ev\":0.0,")
        val grainOn = grainAmount > 0f
        append("\"grain_active\":$grainOn,\"grain_amount\":$grainAmount,\"grain_sublayers_active\":$grainOn")
        // —— 胶片细节强度（r11 第 1 批）——
        // 这三个在引擎里默认都开着且 amount=1.0（params.hpp：DirCouplers.active=true、
        // Glare.active=true、Halation.scatter_amount=1.0）。以前宿主一个都没下发，
        // 等于只能用默认强度；现在显式给值，默认 1.0 时与原来完全一致。
        // 注意 halation_amount 已有独立滑杆（0…4），这里是**散射**分量，不是同一项。
        append(",\"glare_active\":true,\"glare_amount\":${glareAmount},")
        append("\"dir_couplers_active\":true,\"dir_couplers_amount\":${dirCouplersAmount},")
        // 这一行**不能**以逗号结尾：紧接着的片边分支自己就以逗号开头，
        // 多一个逗号就成了 `1.0,,"overscan_active"`，引擎解析器读下一个 key 时报
        // "expected a string at byte N"，整帧渲染失败（r11 初版即此错，画面全黑）。
        append("\"halation_scatter_amount\":${halationScatter}")
        // 片边（引擎真实 overscan）：开启时把格式/模式/seed/雾/漏光/片门/齿孔/载体交给引擎
        // forceNoOverscan 只由分级自救写入：卡死重试时临时按"无片边"下发，不改用户的开关状态。
        if (overscanActive && !forceNoOverscan) {
            append(",\"overscan_active\":true,\"overscan_format\":\"$overscanFormat\",\"overscan_mode\":\"$overscanMode\",")
            append("\"overscan_camera_seed\":$overscanCameraSeed,\"overscan_frame_seed\":$overscanFrameSeed,")
            append("\"overscan_fog\":$overscanFog,\"overscan_leaks\":$overscanLeaks,")
            append("\"overscan_gate\":\"$overscanGate\",\"overscan_holes\":\"$overscanHoles\",\"overscan_carrier\":\"$overscanCarrier\",")
            // [r11 第 3 批] 光圈与帧号。
            // f_number = 0 → 不印光圈（引擎语义）；frame_number = 0 → 仍由随机种子决定
            // 帧号（overscan_port.cpp:1687「frame_number > 0 才采用」）。所以这两个默认值
            // 都是 0，不会改变现有片边的输出。
            append("\"overscan_f_number\":${overscanFNumber},")
            append("\"overscan_frame_number\":${overscanFrameNumber},")
            // [v0.8.93-r2] 片边上印什么字（RFC-032 的 edge_text）。
            // 引擎侧只认一行文字，位置/字体/字重/截断全由胶片自带的版式决定：
            // edge_look_for(stock) 分出 Kodak、Fujifilm 负片、Fujifilm 反转片、
            // Ilford、CineStill 几套印法，135 走 Helvetica 或 5×7 点阵，120 走
            // 点阵（Fuji 版式还会把 "FUJI PRO400H" 拆成厂标和型号）。所以这里
            // 唯一要做对的事是**给出该胶片在该片基上真实印的那串字**。
            // 诊断：delta 那一行太长，日志按 600 字符截断，边码文字正好被切掉。
            // 单独打一条短记录，免得"到底发没发文字"永远只能靠猜。
            val edgeTxt = if (overscanEdgeText && !forceNoEdgeText) edgeTextFor(filmVariant, edgeGauge(overscanFormat)) else ""
            Diagnostics.log("render", "EDGE fmt=$overscanFormat gauge=${edgeGauge(overscanFormat)} " +
                "text=\"$edgeTxt\" len=${edgeTxt.length} date=${dateBack.active}/${dateBack.style}/${dateBack.placement} " +
                "src=${sourceW}x$sourceH forceNoText=$forceNoEdgeText")
            append("\"overscan_edge_text\":\"$edgeTxt\"")
            // 开源要求「先裁到片门」(crop the picture to the gate first)：照片画幅必须等于所选门幅
            // 的长/短比，否则引擎拒绝。这里按所选格式自动居中裁到门幅（geometry crop 渲染链先于片边）。
            // geometry_crop 是粘性的：delta 不传会残留上一次的裁切，故每次都显式写全图或门幅裁切。
            var cw = 1.0; var ch = 1.0
            val w = sourceW.toDouble(); val h = sourceH.toDouble()
            if (w > 0 && h > 0) {
                val gate = osGateRatio(overscanFormat)
                val cur = maxOf(w, h) / minOf(w, h)
                if (kotlin.math.abs(cur / gate - 1.0) > 0.05) {
                    val (nw, nh) = if (cur > gate) {
                        val tl = minOf(w, h) * gate
                        if (w >= h) Pair(tl / w, 1.0) else Pair(1.0, tl / h)
                    } else {
                        val ts = maxOf(w, h) / gate
                        if (w >= h) Pair(1.0, ts / h) else Pair(ts / w, 1.0)
                    }
                    if (nw in 0.05..1.0 && nh in 0.05..1.0) { cw = nw; ch = nh }
                }
            }
            // [DEYVA-FIX v0.8.93] 片门画面破损的**根因**就在这里。
            // 引擎的 geometry_crop_x/y 是裁剪窗的**左上角**（nodes.metal /
            // spk_geometry_resample_df.comp 里用 (crop_x + crop_w/2) 求中心），
            // 不是中心点。原来固定写 0.5/0.5，而绝大多数照片本来就已是门幅比例、
            // 于是 crop_w=crop_h=1.0 —— 窗口变成 [0.5w, 1.5w] × [0.5h, 1.5h]：
            // 整幅画面右移半帧，右边界和下边界落到源图外，着色器把越界样本钳到
            // 最后一列/最后一行（`if (fx.x >= w1) { x0f = w1; ty = 0.0; }`），
            // 于是门内呈现：左上 1/4 真画面 + 右侧「最后一列」拉成的横条 +
            // 下方「最后一行」拉成的竖条 + 右下角纯色。
            // 居中裁剪的左上角就是 (1 - crop_w)/2、(1 - crop_h)/2；
            // crop_w/h == 1 时它恰好是 0，geometry 走 identity 分支（连节点都不跑）。
            val cx = (1.0 - cw) / 2.0
            val cy = (1.0 - ch) / 2.0
            android.util.Log.i("Deyva",
                "overscan: fmt=$overscanFormat mode=$overscanMode gate=$overscanGate holes=$overscanHoles carrier=$overscanCarrier " +
                "fog=$overscanFog leaks=$overscanLeaks src=${sourceW}x$sourceH crop=${"%.4f".format(cw)}x${"%.4f".format(ch)} " +
                "origin=${"%.4f".format(cx)},${"%.4f".format(cy)}")
            append(",\"geometry_crop_x\":$cx,\"geometry_crop_y\":$cy,\"geometry_crop_w\":$cw,\"geometry_crop_h\":$ch")
            // [r11 第 2 批] 片边锁住画框：旋转 / 转向 / 翻转全部复位为 identity。
            // 门槛比例是引擎按 crop 推出来的，插入旋转会让"先裁到片门"的前提失效 ——
            // 正是 r1 那次画面破损的同一雷区。上游 CropSection 也这么锁
            // （RFC-032 §17.5：片边开启时裁剪被占用，关掉才恢复用户的裁剪值）。
            append(",\"geometry_rotation_deg\":0.0,\"geometry_quarter_turns\":0,")
            append("\"geometry_flip_h\":false,\"geometry_flip_v\":false")
        } else {
            // [FIX 0.8.93-r1] 片边开不回去的**唯一**原因在这里。
            // 引擎的 apply_delta() 只写 delta 里**出现过**的字段（params.cpp 里
            // `for (const auto& kv : delta.fields())`），没出现的字段保持原值。
            // 所以关闭片边时若只复位 geometry_crop 而不下发 overscan_active，
            // 引擎侧的 overscan.active 仍是上一次的 true，片边就一直印在画面上
            // —— 这正是"开关拨回去没反应、必须杀进程才恢复"的成因。
            // overscan_active 是非 live 的 SHOOT 字段，传 false 会让引擎重建管线
            // （canvas 回落到源图尺寸）并丢弃负片缓存重渲，正是关掉片边该做的事。
            append(",\"overscan_active\":false,")
            // [r11 第 2 批] 片边关闭时几何交给用户：裁剪比例 + 拉直（带 refit）+ 90° 转 + 翻转。
            // computeCrop 处理了「左上角 vs 中心」这个 r1 的坑，以及拉直后的自动收缩。
            val c = computeCrop(sourceW.toDouble(), sourceH.toDouble(), cropRatioIdx, rotationDeg.toDouble())
            append("\"geometry_crop_x\":${c[0]},\"geometry_crop_y\":${c[1]},")
            append("\"geometry_crop_w\":${c[2]},\"geometry_crop_h\":${c[3]},")
            append("\"geometry_rotation_deg\":${rotationDeg},")
            append("\"geometry_quarter_turns\":${quarterTurns},")
            append("\"geometry_flip_h\":${flipH},\"geometry_flip_v\":${flipV}")
        }
        // ---- 日期后背（RFC-031）----
        // 与片边一样是粘性字段：active 必须**每帧**显式下发，否则关不掉
        // （apply_delta 只写 delta 里出现过的键）。它是 SHOOT 层，改动会重冲负片。
        append(",\"date_imprint_active\":${dateBack.active}")
        if (dateBack.active) {
            // 日期文本由宿主排好再交给引擎（引擎只画字形，不认日历）。
            // 开源默认日式：`'26 11 4` —— 两位年份带撇号、月日无前导零。
            val cal = java.util.Calendar.getInstance()
            val d0 = photoDate
            val yy = (d0?.get(0) ?: cal.get(java.util.Calendar.YEAR)) % 100
            val mm = d0?.get(1) ?: (cal.get(java.util.Calendar.MONTH) + 1)
            val dd = d0?.get(2) ?: cal.get(java.util.Calendar.DAY_OF_MONTH)
            val dateTxt = "'%02d %d %d".format(yy, mm, dd)
            // data 面印拍摄数据，lcd/dots 面印日期（RFC-031/033）
            val txt = if (dateBack.style == "data") photoDataLine else dateTxt
            append(",\"date_imprint_style\":\"${dateBack.style}\",")
            append("\"date_imprint_text\":\"${jsonEsc(txt)}\",")
            // placement：frame=画面内四角，rebate=齿孔间（135）/片边（120）。
            // 引擎在 120 的无片边情况下会直接 return：那行本来就没地方印。
            append("\"date_imprint_placement\":\"${dateBack.placement}\",")
            append("\"date_imprint_corner\":\"${dateBack.corner}\",")
            append("\"date_imprint_size\":${dateBack.size},\"date_imprint_ev\":${dateBack.ev},")
            // [r11 第 3 批] 日期距画框边缘的距离（mm，仅 placement=frame 有效）。
            // 默认 3.0 / 2.4 与引擎默认一致；只有用户拖过滑杆才不同。
            append("\"date_imprint_inset_x\":${dateInsetX},\"date_imprint_inset_y\":${dateInsetY},")
            // 数据行：仅当日期面额外带数据时空着（保持与开源同为一次曝光）
            append("\"date_imprint_data_text\":\"${jsonEsc(photoDataLine)}\"")
        }
        // —— 暗房放大机（r11 第 1 批）——
        // 这 4 个都是 PRINT 层中「改了不需要重建管线」的字段（params.cpp:36-38），
        // 所以拖滑杆只重印相纸，不重冲负片。
        // 引擎的 print_exposure 是**反**的：数值越小印得越亮，UI 里已经翻成正向（见 FormatTab）。
        // 默认值 1 / 0 / 0 / 0 与引擎默认完全一致。
        append(",\"print_exposure\":${printExposure},")
        append("\"y_filter_shift\":${yFilterShift},\"m_filter_shift\":${mFilterShift},")
        append("\"preflash_exposure\":${preflashExposure}")
        // —— 直扫底片（r11 第 4 批）——
        // 上游的 No Print Profile：不走印相纸那一段，直接把冲好的底片当被摄物看
        // （负片带橙色片基 mask，反转片就是正像）。引擎里 print_stock 照旧保留有效值
        // —— 它只是被跳过，不是被清空，所以关掉开关立刻回到原来那张相纸。
        // 必须每帧显式下发：apply_delta 只写出现过的键（同 overscan / date_imprint）。
        append(",\"scan_film\":$scanFilm")
        append("}")
    }

    // [FIX 0.8.93-r11.1] delta 发出前的 JSON 自检。
    // 这段 JSON 是手工拼字符串拼出来的，最容易犯且最难查的错就是逗号（多一个 / 少一个）。
    // 引擎只会回一句 "params_delta: expected a string at byte 572" —— 既不说哪个字段，
    // 也不说多了还是少了，而结果是**整帧渲染全部失败**（r11 初版就是这个毛病）。
    // 这里用 org.json 先过一遍：合法就原样返回，不合法就把出错字节附近 100 字符
    // 打进诊断日志，一眼能看出坏在哪个键上。开销是解析 1.6 KB，可忽略。
    fun deltaSelfCheck(d: String): String {
        try {
            org.json.JSONObject(d)
        } catch (e: Exception) {
            val msg = (e.message ?: "").take(200)
            val at = Regex("character (\\d+)").find(msg)?.groupValues?.get(1)?.toIntOrNull() ?: -1
            val win = if (at >= 0 && at <= d.length)
                d.substring(maxOf(0, at - 50), minOf(d.length, at + 50)) else ""
            Diagnostics.log("render", "DELTA 非法 len=${d.length} err=$msg" +
                if (win.isNotEmpty()) " 附近=\"$win\"" else "")
        }
        return d
    }

    // ===== 配方快照（r11 第 0 批）=====
    // 存**完整**快照，不是差异。引擎 apply_delta 只写「出现过」的键，若只存用户
    // 改过的字段，应用配方时上一套的片边 / 日期会残留下来 —— r1 那个「片边关不掉、
    // 必须杀进程」就是同一机制。所以这里把全部状态都写进去，应用时全量下发。
    fun recipeSnapshot(): String {
        val o = org.json.JSONObject()
        // 片基与配光
        o.put("film", filmVariant); o.put("print", printVariant)
        o.put("formatIdx", formatIdx); o.put("ev", exposureEv.toDouble())
        o.put("halation", halationAmount.toDouble()); o.put("grain", grainAmount.toDouble())
        o.put("antihalation", antihalationRemoved)
        // 胶片细节强度
        o.put("glareAmount", glareAmount.toDouble())
        o.put("dirCouplersAmount", dirCouplersAmount.toDouble())
        o.put("halationScatter", halationScatter.toDouble())
        // 暗房放大机
        o.put("printExposure", printExposure.toDouble())
        o.put("yShift", yFilterShift.toDouble()); o.put("mShift", mFilterShift.toDouble())
        o.put("preflash", preflashExposure.toDouble())
        // 相机侧
        o.put("cameraFilter", cameraFilter); o.put("aeMethod", autoExposureMethod)
        o.put("lensBlur", lensBlurUm.toDouble())
        // 几何
        o.put("rotation", rotationDeg.toDouble()); o.put("turns", quarterTurns)
        o.put("flipH", flipH); o.put("flipV", flipV); o.put("cropRatio", cropRatioIdx)
        // 片边
        o.put("osActive", overscanActive); o.put("osFormat", overscanFormat)
        o.put("osMode", overscanMode); o.put("osFog", overscanFog.toDouble())
        o.put("osLeaks", overscanLeaks.toDouble()); o.put("osGate", overscanGate)
        o.put("osHoles", overscanHoles); o.put("osCarrier", overscanCarrier)
        o.put("osEdgeText", overscanEdgeText)
        o.put("osCameraSeed", overscanCameraSeed); o.put("osFrameSeed", overscanFrameSeed)
        o.put("osFNumber", overscanFNumber.toDouble()); o.put("osFrameNumber", overscanFrameNumber)
        // 日期后背
        o.put("dateActive", dateBack.active); o.put("dateStyle", dateBack.style)
        o.put("datePlacement", dateBack.placement); o.put("dateCorner", dateBack.corner)
        o.put("dateSize", dateBack.size.toDouble()); o.put("dateEv", dateBack.ev.toDouble())
        o.put("dateInsetX", dateInsetX.toDouble()); o.put("dateInsetY", dateInsetY.toDouble())
        // 输出模式
        o.put("scanFilm", scanFilm)
        return o.toString()
    }

    /** 应用快照。缺的键保持当前值（旧配方向前兼容），改完触发一次渲染。 */
    fun applyRecipe(json: String): Boolean {
        val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return false
        filmVariant = o.optString("film", filmVariant)
        printVariant = o.optString("print", printVariant)
        formatIdx = o.optInt("formatIdx", formatIdx).coerceIn(0, FORMATS.lastIndex)
        exposureEv = o.optDouble("ev", exposureEv.toDouble()).toFloat()
        halationAmount = o.optDouble("halation", halationAmount.toDouble()).toFloat()
        grainAmount = o.optDouble("grain", grainAmount.toDouble()).toFloat()
        antihalationRemoved = o.optBoolean("antihalation", antihalationRemoved)

        glareAmount = o.optDouble("glareAmount", glareAmount.toDouble()).toFloat()
        dirCouplersAmount = o.optDouble("dirCouplersAmount", dirCouplersAmount.toDouble()).toFloat()
        halationScatter = o.optDouble("halationScatter", halationScatter.toDouble()).toFloat()

        printExposure = o.optDouble("printExposure", printExposure.toDouble()).toFloat()
        yFilterShift = o.optDouble("yShift", yFilterShift.toDouble()).toFloat()
        mFilterShift = o.optDouble("mShift", mFilterShift.toDouble()).toFloat()
        preflashExposure = o.optDouble("preflash", preflashExposure.toDouble()).toFloat()

        cameraFilter = o.optString("cameraFilter", cameraFilter)
        autoExposureMethod = o.optString("aeMethod", autoExposureMethod)
        lensBlurUm = o.optDouble("lensBlur", lensBlurUm.toDouble()).toFloat()

        rotationDeg = o.optDouble("rotation", rotationDeg.toDouble()).toFloat()
        quarterTurns = o.optInt("turns", quarterTurns)
        flipH = o.optBoolean("flipH", flipH); flipV = o.optBoolean("flipV", flipV)
        cropRatioIdx = o.optInt("cropRatio", cropRatioIdx)

        overscanActive = o.optBoolean("osActive", overscanActive)
        overscanFormat = o.optString("osFormat", overscanFormat)
        overscanMode = o.optString("osMode", overscanMode)
        overscanFog = o.optDouble("osFog", overscanFog.toDouble()).toFloat()
        overscanLeaks = o.optDouble("osLeaks", overscanLeaks.toDouble()).toFloat()
        overscanGate = o.optString("osGate", overscanGate)
        overscanHoles = o.optString("osHoles", overscanHoles)
        overscanCarrier = o.optString("osCarrier", overscanCarrier)
        overscanEdgeText = o.optBoolean("osEdgeText", overscanEdgeText)
        overscanCameraSeed = o.optInt("osCameraSeed", overscanCameraSeed)
        overscanFrameSeed = o.optInt("osFrameSeed", overscanFrameSeed)
        overscanFNumber = o.optDouble("osFNumber", overscanFNumber.toDouble()).toFloat()
        overscanFrameNumber = o.optInt("osFrameNumber", overscanFrameNumber)

        dateBack = dateBack.copy(
            active = o.optBoolean("dateActive", dateBack.active),
            style = o.optString("dateStyle", dateBack.style),
            placement = o.optString("datePlacement", dateBack.placement),
            corner = o.optString("dateCorner", dateBack.corner),
            size = o.optDouble("dateSize", dateBack.size.toDouble()).toFloat(),
            ev = o.optDouble("dateEv", dateBack.ev.toDouble()).toFloat(),
        )
        dateInsetX = o.optDouble("dateInsetX", dateInsetX.toDouble()).toFloat()
        dateInsetY = o.optDouble("dateInsetY", dateInsetY.toDouble()).toFloat()
        scanFilm = o.optBoolean("scanFilm", scanFilm)

        // 新配方不继承"分级自救"留下的临时省略状态
        forceNoOverscan = false; forceNoEdgeText = false
        renderTick++
        thumbReq++
        return true
    }

    // 冷启动读一次配方列表（文件不存在就是空表）
    LaunchedEffect(Unit) { recipes = RecipeStore.load(ctx) }

    fun doRender(eng: SpektraEngine, sess: Long, reason: String, timeoutMs: Long = 25000L): Bitmap? {
        Diagnostics.log("render", "[$reason] ${filmVariant}/${printVariant}")
        val t0 = System.currentTimeMillis()
        var result: Bitmap? = null
        // 本次渲染用的那把锁：中途可能被自愈换掉，线程必须持有"自己那一把"，
        // 否则解锁时会把新闸门错解（IllegalMonitorState）或放掉别人的锁。
        val gate = renderGate
        // 分阶段记录当前位置，卡死时能说出卡在哪儿（原生调用不可中断，只能靠这个定位）
        val stage = java.util.concurrent.atomic.AtomicReference("初始化")
        val t = Thread {
            try {
                mainRenderPending = true
                mainRenderPendingAt = System.currentTimeMillis()
                setStep(1, false, true)
                stage.set("buildDelta")
                val delta = deltaSelfCheck(buildDelta())
                if (overscanActive) Diagnostics.log("render", "delta=${delta.take(600)}")
                // 串行化：与缩略图渲染互斥，避免并发抢占 Vulkan GPU
                if (!gate.tryLock(20, java.util.concurrent.TimeUnit.SECONDS)) {
                    Diagnostics.log("render", "闸门被卡死的旧渲染占用 20s，放弃本次")
                    stage.set("gate-blocked")
                } else {
                    try {
                        var st = System.currentTimeMillis()
                        stage.set("setParams")
                        eng.setParams(sess, delta)
                        Diagnostics.log("render", "  setParams ${System.currentTimeMillis() - st}ms")
                        st = System.currentTimeMillis()
                        stage.set("solve")
                        try { eng.solve(sess, "exposure") } catch (e: Exception) { Diagnostics.log("render", "solve 异常: ${e.message}") }
                        Diagnostics.log("render", "  solve ${System.currentTimeMillis() - st}ms")
                        // 渲染前先问一次布局：卡死时也能在日志里看到这一帧到底按哪种版式画、
                        // 画布多大。0.8.93 里是把这句放在渲染之后，一卡就什么都看不到。
                        if (overscanActive && sess != 0L) {
                            try {
                                val pre = eng.overscanLayout(sess)
                                Diagnostics.log("render", "PREOVS ${pre.take(300)}")
                            } catch (e: Exception) { Diagnostics.log("render", "PREOVS 失败: ${e.message}") }
                        }
                        st = System.currentTimeMillis()
                        stage.set("renderToBitmap")
                        setStep(1, true, false); setStep(2, false, true)
                        // [r11·第0批] 只改了 PRINT 层（相纸 / 放大机 / 光泽）时走 spk_reprint：
                        // 复用已缓存的负片直接重印相纸，跳过重冲 —— 这是"切相纸慢"的根因解。
                        // 首次渲染没有负片缓存会失败，此时自动回退到完整渲染，行为不变。
                        var b: Bitmap? = null
                        val prevDelta = lastRenderedDelta.get()
                        if (prevDelta != null && onlyPrintLayerChanged(prevDelta, delta)) {
                            stage.set("reprint")
                            val tRp = System.currentTimeMillis()
                            b = eng.reprintToBitmap(sess, "live")
                            if (b != null) {
                                Diagnostics.log("render", "  reprint 命中（只改 PRINT 层，免重冲）${System.currentTimeMillis() - tRp}ms")
                            } else {
                                Diagnostics.log("render", "  reprint 未命中，回退完整渲染")
                            }
                        }
                        if (b == null) {
                            stage.set("renderToBitmap")
                            b = eng.renderToBitmap(sess, "live")
                        }
                        result = b
                        // 只有渲染真的成功才记快照，否则下一次仍会走完整渲染
                        if (b != null) lastRenderedDelta.set(delta)
                        Diagnostics.log("render", "  render ${System.currentTimeMillis() - st}ms")
                    } finally {
                        gate.unlock()
                    }
                    stage.set("done")
                    Diagnostics.log("render", "renderToBitmap(live) OK ${System.currentTimeMillis() - t0}ms ${result?.width}x${result?.height}")
                    if (overscanActive && sess != 0L) {
                        try {
                            val ovs = eng.overscanLayout(sess)
                            Diagnostics.log("render", "OVSLAYOUT $ovs")
                            // [r7] 边码审计单独摘成一行一条：布局 JSON 有两三 KB，
                            // 眼睛找不到 "imp:" 那几个字段。这里把它们拎出来：
                            //   imp:text=..  宿主实际下发的边码字数（0 = 没给文字）
                            //   imp0:WxH+X+Y ink=..  这一组的遮罩矩形与"墨量"
                            //   imp1:DROP   这一组整个落在画布外，被丢了
                            for (m in Regex("imp[^;\"{}]*;").findAll(ovs)) {
                                Diagnostics.log("render", "IMPRINT ${m.value}")
                            }
                        } catch (e: Exception) { /* 诊断失败不影响渲染 */ }
                    }
                    setStep(2, true, false); setStep(3, true, false)
                }
            } catch (e: Exception) {
                Diagnostics.log("render", "异常: ${e.message} lastError=${runCatching { eng.lastError() }.getOrNull()}")
            } finally {
                mainRenderPending = false
            }
        }
        t.start()
        // 分片等待：每 5s 报一次当前阶段，卡死也能从日志看出卡在哪一步（原生调用无法中断）
        var waited = 0L
        while (waited < timeoutMs && t.isAlive) {
            t.join(5000L); waited += 5000L
            if (t.isAlive) {
                // 引擎自己报的"正在跑的节点"（spk_progress 不拿 session 锁，
                // 所以镜头卡死时这一句仍能读到）。这是区分"卡在片边光栅化"
                // 与"卡在 Vulkan 提交/等待"的唯一现场证据，比宿主阶段名准。
                val node = java.util.concurrent.atomic.AtomicReference("?")
                val probe = Thread {
                    runCatching {
                        val js = eng.progressStage(sess)
                        node.set(js.substringAfter("\"stage\":", "?").substringBefore(",").trim('"').take(60))
                    }
                }
                probe.isDaemon = true
                probe.start(); probe.join(500L)
                Diagnostics.log("render", "[$reason] 已等 ${waited / 1000}s，卡在 stage=${stage.get()}，引擎节点=${node.get()}")
            }
        }
        if (t.isAlive) {
            Diagnostics.log("render", "[$reason] 渲染超时(${timeoutMs / 1000}s)，卡在 stage=${stage.get()}，先请求取消")
            // [r11·第0批] 先让引擎在下一个节点边界退出（spk_cancel 不拿 session 锁，
            // 允许渲染进行中从别的线程调）。取消成功的话线程自己会跑完 finally 并解锁，
            // 闸门保持干净 —— 比原来"直接换一把新锁、让旧线程烂着"好得多。
            runCatching { eng.cancel(sess) }
            t.join(1500L)
            if (!t.isAlive) {
                Diagnostics.log("render", "[$reason] 取消生效，线程已退出，闸门未被污染")
                renderWedged = false
                mainRenderPending = false
                return result
            }
            Diagnostics.log("render", "[$reason] 取消未生效（卡在不可中断的位置），换闸门")
            // 换闸门：卡死线程仍握着旧锁，新渲染立刻可用（不换的话整机渲染就此报废）
            renderGate = java.util.concurrent.locks.ReentrantLock()
            renderWedged = true
            // [r9] 那根线程还活着，它自己的 finally 一时半会儿跑不到；这个标志若悬着，
            // 缩略图会被永久判定为"该让位主渲染"而集体不渲（格子全空）。这里直接放掉 ——
            // 真有一次主渲染在跑，它下一帧会重新置起来。
            mainRenderPending = false
            return null
        }
        renderWedged = false
        return result
    }

    // 自愈：主渲染超时（原生调用卡死，多半是 Vulkan 设备挂起）后，用**新引擎**
    // （新 Vulkan device）+ 新 session 顶上去。
    // 旧引擎故意不释放：卡死的 session 锁在它内部永远放不出来，sessionRelease 自己
    // 会卡住；直接丢句柄，让它烂在那根死线程里，别拖累界面。
    fun recoverRender(why: String) {
        val px = photoData
        if (px == null) { Diagnostics.log("heal", "无源图，跳过自愈"); renderWedged = false; return }
        renderWedged = false
        val t0 = System.currentTimeMillis()
        Diagnostics.log("heal", "开始重建引擎（$why）")
        try {
            val ne = SpektraEngine(ctx)
            if (ne.initError != null) {
                Diagnostics.log("heal", "新引擎创建失败：${ne.initError}"); engineError = "引擎重建失败：${ne.initError}"; return
            }
            val s = ne.open(px.first, px.second, px.third, 3, "{\"preview_long_edge\":1280}")
            if (s == 0L) { Diagnostics.log("heal", "重新打开图片失败：${ne.lastError()}"); return }
            engine = ne
            session = s
            renderGate = java.util.concurrent.locks.ReentrantLock()
            Diagnostics.log("heal", "自愈完成 ${System.currentTimeMillis() - t0}ms，会话已换新")
        } catch (t: Throwable) {
            Diagnostics.log("heal", "自愈异常：${t.message}")
        }
    }

    // 换引擎后重试一次
    fun retryAfterHeal(why: String): Bitmap? {
        recoverRender(why)
        if (session == 0L) { Diagnostics.log("heal", "$why：会话没换成，跳过该级"); return null }
        val e2 = engine ?: return null
        return doRender(e2, session, why, 12000L)
    }

    // 渲染 + 分级自救。卡死时逐级重试，最后一级回到 r1 基线（关掉片边），
    // 保证界面永远能出图，不再需要杀进程。
    // 每一级的结论都写进日志 —— 这本身就是二分：哪一级开始能出图，祸首就是上一级剥掉的那个参数。
    fun renderWithHeal(eng0: SpektraEngine, sess0: Long, reason: String): Bitmap? {
        val b0 = doRender(eng0, sess0, reason, 12000L)
        if (b0 != null) return b0
        if (!renderWedged) return null
        Diagnostics.log("heal", "=== $reason 卡死，开始分级自救 ===")
        // 第 1 级：同参数，换新引擎 + 新会话
        retryAfterHeal("$reason-r1换引擎")?.let {
            Diagnostics.log("heal", "结论：换引擎即恢复 —— 与参数无关，偏向设备/会话状态")
            return it
        }
        // 第 2 级：关掉边码文字
        if (overscanActive && overscanEdgeText) {
            forceNoEdgeText = true
            Diagnostics.log("heal", "第2级：关闭边码文字后重试")
            val b2 = retryAfterHeal("$reason-r2无边码")
            if (b2 != null) {
                // [r5] 不再把用户的开关悄悄拨到关：那正是"有时有字有时没字"的来源 ——
                // 一次卡死之后整场都印不出字，而开关看着还是开的/或者被悄悄关了用户没发现。
                // 现在只临时省略文字，并明确写在状态栏；换片幅或重开文字开关就再试一次。
                Diagnostics.log("heal", "结论：卡死由【边码文字】引起 —— 关字即出图；开关保持开启，换片幅后重试")
                status = "该片幅下边码文字会让引擎卡住，本次先省略；换片幅或重开「边码文字」会再试"
                return b2
            }
            forceNoEdgeText = false        // 不是文字的问题，把开关还给用户
        }
        // 第 3 级：关片边，回到 r1 基线
        if (overscanActive) {
            Diagnostics.log("heal", "第3级：临时关闭片边后重试")
            forceNoOverscan = true
            val b3 = retryAfterHeal("$reason-r3无片边")
            if (b3 != null) {
                overscanActive = false     // 界面同步关掉
                Diagnostics.log("heal", "结论：卡死由【片边 $overscanFormat】本身引起；已关片边出图")
                status = "该构图下片边会卡死引擎，已临时关闭片边（可用「诊断」导出日志）"
                return b3
            }
            forceNoOverscan = false
        }
        Diagnostics.log("heal", "三级重试都没出图（连片边都关了），问题在更底层")
        status = "渲染卡死（三级重试均失败），请用「诊断」导出日志"
        return null
    }

    // 按需渲染一组型号的缩略图，复用同一 session，缩略图不做曝光求解以提速。
    // key = "film@print"（双维度）：胶片区渲染「各胶片 × 当前相纸」，相纸区渲染「当前胶片 × 各相纸」，
    // 因此切胶片/切相纸都会让对应组合 key 变化 → 缺失 → 重渲，缩略图色调始终反映当前胶片×相纸。
    //
    // [r9] 尺寸从"引擎 preview tier(=3400，小源夹回 600px)"改成 live tier + 会话设置
    // `preview_long_edge`（下限 800，实际由 384 px 的缩略图源夹住）：像素降一个数量级，
    // 内存从 28 MB 降到 11 MB —— 这就是"缩略图要小、别吃内存和 CPU"。
    // 渲染结果按 照片指纹×胶片×相纸 落到 cacheDir（ThumbStore），重进 App 先命中磁盘，不重算。
    fun renderThumbs(eng: SpektraEngine, ts: Triple<FloatArray, Int, Int>, photoKey: String,
                     filmId: String, printId: String,
                     ids: List<Variant>, section: Int, shouldCancel: () -> Boolean): Map<String, Bitmap> {
        val out = mutableMapOf<String, Bitmap>()
        val t0 = System.currentTimeMillis()
        Diagnostics.log("thumb", "渲染 ${ids.size} 张缩略图 (section=$section film=$filmId print=$printId edge=${ThumbStore.EDGE})")
        // 与主渲染共用同一把（可替换的）闸门；抢不到就让位，绝不阻塞主渲染。
        // open/release 也必须在闸门里（r5）：它们和渲染共用引擎的 Vulkan 缓冲池。
        val gate = renderGate
        val locked = try {
            gate.tryLock(12, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: InterruptedException) { Thread.currentThread().interrupt(); false }
        if (!locked) { Diagnostics.log("thumb", "闸门被占用 12s，跳过本次缩略图"); return out }
        var s = 0L
        var gatePreempt = false
        var fail = 0
        var staleFlag = false
        // 每张缩略图的平均色：一行就能看出"到底渲没渲出不同的色调"（都相同 = 没生效）
        val avgs = ArrayList<String>(ids.size)
        try {
            // 一组缩略图的输入侧参数是同一份（同一张照片、同一个片幅），循环外算一次
            val inDelta = inputDelta()
            s = eng.open(ts.first, ts.second, ts.third, 3, "{\"preview_long_edge\":${ThumbStore.EDGE}}")
            if (s == 0L) { Diagnostics.log("thumb", "open 失败 ${eng.lastError()}"); return out }
            for (v in ids) {
                // 主渲染优先：用户切胶片/相纸触发主渲染时，缩略图立即让位，避免饿死主渲染。
                // 但**陈旧**的 pending（那次渲染已超时）不算——否则一次卡死会让缩略图永久罢工。
                val pendingFresh = mainRenderPending &&
                    System.currentTimeMillis() - mainRenderPendingAt < 20_000L
                if (pendingFresh) { gatePreempt = true; Diagnostics.log("thumb", "让位主渲染，中断缩略图"); break }
                if (shouldCancel()) { staleFlag = true; Diagnostics.log("thumb", "取消渲染（切了 tab/换了胶片）"); break }
                try {
                    // 胶片区：film_stock=各胶片, print_stock=当前相纸；相纸区：film_stock=当前胶片, print_stock=各相纸
                    val fs = if (section == 0) v.id else filmId
                    val ps = if (section == 0) printId else v.id
                    // 去碳层(CineStill)缩略图同样需 headroom_ev=0 跳过未移植的 spk_highlight_headroom kernel
                    val hs = if (fs.startsWith("cinestill_")) ",\"halation_headroom_ev\":0.0" else ""
                    // 相纸差异（表面光泽 glare）在 52 dp 上仍看得出来，保留；颗粒在 256 px 上
                    // 只有一两个像素一颗，印出来是脏点而不是颗粒感，缩略图统一关掉。
                    val keepGlare = section == 1
                    // [r9] 输入色彩空间必须和主渲染一致（buildDelta 里那三行）。原来缩略图没带这几项，
                    // 引擎就按默认（线性 ProPhoto）去解释 sRGB 编码的照片 —— 结果是所有缩略图都发灰发白、
                    // 彼此差别被压平，看起来不像"各胶片的颜色"。缩略图和主图是同一份 float，处理必须同源。
                    eng.setParams(s, "{\"film_stock\":\"$fs\",\"print_stock\":\"$ps\"$hs,"
                        + inDelta
                        + "\"auto_exposure\":false,\"exposure_compensation_ev\":0.0,"
                        // 片边/日期背印在 52 dp 上完全看不见，却是整个流水线里最贵的一步（CPU 光栅化 + GPU 合成），
                        // 26 张里白白多花一倍时间。显式关掉，别依赖粘性 delta 的默认值。
                        + "\"overscan_active\":false,\"date_imprint_active\":false,"
                        + "\"grain_active\":false,\"halation_active\":false,\"dir_couplers_active\":false,\"glare_active\":$keepGlare}")
                    val b = eng.renderToBitmap(s, "live", quiet = true)
                    if (b != null) {
                        out["$fs@$ps"] = b
                        ThumbStore.save(ctx, photoKey, fs, ps, b)
                        avgs.add(avgHex(b))
                    } else { fail++ }
                } catch (e: Exception) { fail++; Diagnostics.log("thumb", "${v.id} 失败: ${e.message}") }
            }
        } finally {
            // 释放也在闸门里：它把缓冲池的引用还给引擎，与渲染同一份内存账本
            if (s != 0L) runCatching { eng.sessionRelease(s) }
            gate.unlock()
        }
        // 一行说清这次到底成了几张、为什么没成 —— 用户日志里一眼能定位。
        // 每张的平均色也打出来：全部相同就说明色调没跟着胶片变（stock 没生效或尺寸设置被拒）。
        Diagnostics.log("thumb", "缩略图完成 ${out.size}/${ids.size} 张 ${System.currentTimeMillis() - t0}ms" +
            (if (avgs.isNotEmpty()) " 色=[${avgs.joinToString(",")}] distinct=${avgs.distinct().size}" else "") +
            (if (fail > 0) " 渲染失败=$fail" else "") +
            (if (gatePreempt) " 让位主渲染" else "") +
            (if (staleFlag) " 已过期" else ""))
        return out
    }

    // 主渲染优先补渲：先吃磁盘缓存，再只渲当前组真正缺的那几张。
    fun renderMissingThumbs(eng: SpektraEngine, ts: Triple<FloatArray, Int, Int>, photoKey: String,
                            section: Int, filmId: String, printId: String) {
        val need = if (section == 1) PRINT_VARIANTS else FILM_VARIANTS
        // 1) 磁盘命中：同一张照片＋同一组胶片/相纸，颜色不会变，没必要重算
        val fromDisk = HashMap<String, Bitmap>()
        if (photoKey.isNotEmpty()) {
            for (v in need) {
                val k = if (section == 0) "${v.id}@$printId" else "$filmId@${v.id}"
                if (thumbCache[k] != null) continue
                val fs = if (section == 0) v.id else filmId
                val ps = if (section == 0) printId else v.id
                ThumbStore.load(ctx, photoKey, fs, ps)?.let { fromDisk[k] = it }
            }
            if (fromDisk.isNotEmpty()) {
                thumbCache = thumbCache + fromDisk
                Diagnostics.log("thumb", "磁盘命中 ${fromDisk.size} 张（section=$section）")
            }
        }
        val missing = need.filter {
            val k = if (section == 0) "${it.id}@$printId" else "$filmId@${it.id}"
            thumbCache[k] == null
        }
        if (missing.isEmpty()) return
        val myReq = thumbReq
        runCatching {
            val add = renderThumbs(eng, ts, photoKey, filmId, printId, missing, section) { thumbReq != myReq }
            // 合并时以"渲染结果 + 已命中"为准；期间若被清空（换照片）就不再写回旧图
            if (thumbReq == myReq) thumbCache = thumbCache + add
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            try {
                Diagnostics.log("init", "创建引擎")
                val e = SpektraEngine(ctx); engine = e
                if (e.initError != null) { engineError = "引擎初始化失败：${e.initError}"; Diagnostics.log("init", "create FAIL: ${e.initError}") }
                else {
                    Diagnostics.log("init", "create OK")
                    val testPx = generateTestFrame(960, 720)
                    val s = e.open(testPx, 960, 720, 3, "{\"preview_long_edge\":1280}")
                    session = s
                    val b = doRender(e, s, "init")
                    preview = b
                    // [r9] 没导入照片时，网格里也先给出「每种胶片/相纸 × 内置测试图」的缩略图 ——
                    // 256 px 一套只要几百毫秒，而且写在磁盘缓存里（key=builtin-test），
                    // 之后每次冷启动直接命中。否则用户先看到的是 26 个空格子，会以为缩略图坏了。
                    val ts0 = downsampleFloat(testPx, 960, 720, ThumbStore.SRC_EDGE)
                    thumbSrc = ts0
                    thumbPhotoKey = ThumbStore.BUILTIN_KEY
                }
            } catch (t: Throwable) { engineError = t.stackTraceToString().take(1500); Diagnostics.log("init", "异常: ${t.message}") }
        }
    }

    val pending = pendingImport.value
    // 主渲染优先：导入/切换时置 true，缩略图渲染让位，避免缩略图抢锁饿死主渲染(25s超时)
    var importBusy by remember { mutableStateOf(false) }
    LaunchedEffect(pending) {
        if (pending != null) {
            status = "正在解码照片…"
            Diagnostics.log("import", "收到 Uri=$pending")
            importBusy = true
            withContext(Dispatchers.Default) {
                try {
                    val eng = engine ?: throw IllegalStateException("引擎未就绪")
                    // 释放上一张照片的源数据与缩略图缓存（大 FloatArray，否则连续导入会内存累积 OOM；
                    // 不清空 thumbCache 则新照片缩略图不会重渲，仍显示上一张）。不强制 System.gc，交给系统回收避免停顿。
                    photoData = null
                    thumbCache = emptyMap()
                    // RAW 检测：photopicker 的 Uri 尾段只有数字无扩展名，用 DISPLAY_NAME 拿真实文件名
                    val seg = rawDisplayName(ctx, pending)
                    photoIsRaw = RAW_EXTS.any { seg.endsWith(".$it") }
                    // [r11 第 4 批] 记下源片：导出命名 token 的「原片名」+ 继承 EXIF 的来源
                    srcUri = pending
                    srcName = displayStemName(ctx, pending)
                    Diagnostics.log("import", "源片名=$srcName")
                    val decoded = if (photoIsRaw) {
                        decodeRawPhoto(ctx, pending, eng)?.also { Diagnostics.log("import", "RAW 解码成功(引擎 LibRaw)") }
                            ?: decodePhotoToFloat(ctx, pending)?.also { photoIsRaw = false }
                            ?: throw IllegalArgumentException("无法解码所选图片")
                    } else decodePhotoToFloat(ctx, pending)
                        ?: throw IllegalArgumentException("无法解码所选图片")
                    photoData = decoded; sourceW = decoded.second; sourceH = decoded.third
                    Diagnostics.log("import", "解码 OK ${decoded.second}x${decoded.third}")
                    // 日期后背要的拍摄日与数据行：从 EXIF 取。读不到就让日期后背退回当天、
                    // 并且不印数据行 —— 和一台没设时间的相机一样，不编造数值。
                    runCatching { readExifShooting(ctx, pending) }.getOrNull()?.let { (d, line) ->
                        photoDate = d; photoDataLine = line
                        Diagnostics.log("import", "EXIF 拍摄日=${d?.joinToString("-") ?: "无"} 数据=\"$line\"")
                    }
                    // [r11 第 3 批] 把 EXIF 光圈交给片边 —— 真实胶片边上印着拍摄光圈。
                    // 读不到就归零（= 不印），不编造；换照片时总是以新照片为准。
                    overscanFNumber = runCatching { readExifAperture(ctx, pending) }.getOrDefault(0f)
                    Diagnostics.log("import", "EXIF 光圈=${if (overscanFNumber > 0f) "f/$overscanFNumber" else "无"}")
                    // 生成缩略图专用小源（长边 384）：缩略图渲染用它，避免每次拿全尺寸 float open，
                    // 显著降低内存与耗时；384 对 256 px 的输出还留着裁切余量。
                    val small = downsampleFloat(decoded.first, decoded.second, decoded.third, ThumbStore.SRC_EDGE)
                    thumbSrc = small
                    // [r9] 指纹只取小源的稀疏采样，成本是微秒级；换照片 → 指纹变 → 磁盘缓存自动失效
                    thumbPhotoKey = photoFingerprint(small.first, small.second, small.third)
                    Diagnostics.log("import", "缩略图源 ${small.second}x${small.third} key=$thumbPhotoKey")
                    // 清掉别的照片留下的缩略图文件（缓存目录不该无限长）
                    runCatching { ThumbStore.prune(ctx, thumbPhotoKey) }
                    // release + open 都要在闸门里（r5）：与正在跑的渲染串行，避免同池并发
                    val s = withEngineGate(30000L, "import open") {
                        if (session != 0L) { runCatching { eng.sessionRelease(session) }; session = 0L }
                        eng.open(decoded.first, decoded.second, decoded.third, 3, "{\"preview_long_edge\":1280}")
                    } ?: 0L
                    if (s == 0L) throw IllegalStateException("打开图片失败：${eng.lastError()}")
                    session = s
                    photoBmp = makeThumb(decoded.first, decoded.second, decoded.third, 1600)
                    setStep(0, true, false)
                    status = "已导入 ${decoded.second}×${decoded.third}，正在冲洗…"
                    val b = renderWithHeal(eng, s, "import")
                    // 失败时保留上一帧，不要把画面清空成转圈（转圈会让人以为整个 App 挂了）
                    if (b != null) preview = b
                    status = if (b != null) "冲洗完成" else if (renderWedged) "引擎卡死，正在重建…" else "冲洗未完成，点'诊断'"
                } catch (t: Throwable) { status = "导入失败：${t.message}"; Diagnostics.log("import", "异常: ${t.message}") }
                finally { importBusy = false }
            }
        }
    }
    // 缩略图懒加载：依赖 section + 当前胶片/相纸，切胶片/切相纸都会让组合 key 失效而重渲（色调反映 胶片×相纸）。
    // 只渲当前 tab 对应组，用版本号让切 tab 取消过期渲染；importBusy 期间让位主渲染，避免抢锁饿死。
    LaunchedEffect(section, thumbSrc, thumbPhotoKey, importBusy, filmVariant, printVariant) {
        val ts = thumbSrc; val eng = engine; val pk = thumbPhotoKey
        if (ts != null && eng != null && !importBusy) {
            withContext(Dispatchers.Default) {
                runCatching { renderMissingThumbs(eng, ts, pk, section, filmVariant, printVariant) }
            }
        }
    }

    val eng = engine
    // 去抖渲染：快速连续切换胶片/相纸时合并为最后一次渲染，避免每次 setParams(400-1500ms) 堆积卡顿
    LaunchedEffect(renderTick, filmVariant, printVariant, formatIdx, antihalationRemoved) {
        if (session != 0L && eng != null) {
            delay(250)
            withContext(Dispatchers.Default) {
                // 卡死不再"打到死"：分级自救会逐级剥参数重试，直到能出图，
                // 并且把"哪一级开始能出图"写进日志（这就是二分定位）。
                val b = renderWithHeal(eng, session, "change")
                if (b != null) preview = b
                // 主渲染完成后补渲被让位中断的缩略图
                thumbSrc?.let { ts -> renderMissingThumbs(engine ?: eng, ts, thumbPhotoKey, section, filmVariant, printVariant) }
            }
        }
    }

    Scaffold(containerColor = Color.Black) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopNav(tab, onPickPhoto, { tab = 0 }, { tab = 1 }, { showLog = true }, { showGallery = true })
            // 预览 HDR：开关开启时把预览叠加高光恢复（与导出 gain map 同一曲线），后台计算避免卡顿
            LaunchedEffect(preview, previewHdr) {
                hdrPreviewBmp = if (previewHdr && preview != null)
                    withContext(Dispatchers.Default) { UltraHdrJpeg.hdrLook(preview!!) } else null
            }
            Box(
                Modifier.weight(1f).fillMaxWidth().clipToBounds()
                    .onSizeChanged { prevW = it.width; prevH = it.height }
                    // 手势 1:1 直接操纵：缩放围绕图片中心（保持居中），平移被限制在照片边界内（不露黑底）
                    .pointerInput(Unit) { detectTransformGestures { _, pan, zoom, _ ->
                        val ns = (scaleAnim.value * zoom).coerceIn(1f, 4f)
                        animScope.launch {
                            scaleAnim.snapTo(ns)
                            // 只有纯拖动(zoom≈1)才更新平移，缩放时保持图片居中、不跑位
                            if (zoom <= 1.0001f) {
                                val mul = if (ns > 1f) ns else 1f
                                // 照片 Fit 后的显示尺寸
                                val ib = preview; val iw = ib?.width ?: 0; val ih = ib?.height ?: 0
                                val dw = if (iw > 0 && ih > 0 && prevW > 0) minOf(prevW.toFloat(), prevH.toFloat() * iw / ih) else prevW.toFloat()
                                val dh = if (iw > 0 && ih > 0 && prevH > 0) minOf(prevH.toFloat(), prevW.toFloat() * ih / iw) else prevH.toFloat()
                                val pw = dw * ns; val ph = dh * ns
                                // 照片边缘不能进入预览框内(即不露出黑背景)：|pan| <= (照片尺寸-预览尺寸)/2
                                val mx = maxOf(0f, (pw - prevW) / 2f)
                                val my = maxOf(0f, (ph - prevH) / 2f)
                                panAnim.snapTo(Offset((panAnim.value.x + pan.x * mul).coerceIn(-mx, mx), (panAnim.value.y + pan.y * mul).coerceIn(-my, my)))
                            }
                        }
                    } }
                    // 长按看原图 + 双击弹簧缩放（可中断：手指再次落下即打断，从当前值继续）
                    .pointerInput(Unit) { detectTapGestures(
                        onPress = { showOriginal = true; tryAwaitRelease(); showOriginal = false },
                        onDoubleTap = {
                            if (scaleAnim.value > 1.6f) {
                                animScope.launch {
                                    scaleAnim.animateTo(1f, fluidSpec<Float>(reduceMotion))
                                    panAnim.animateTo(Offset.Zero, fluidSpec<Offset>(reduceMotion))
                                }
                            } else {
                                animScope.launch { scaleAnim.animateTo(2f, fluidSpec<Float>(reduceMotion)) }
                            }
                        }
                    ) },
                contentAlignment = Alignment.Center
            ) {
                val bmp = when {
                    showOriginal -> photoBmp
                    previewHdr && hdrPreviewBmp != null -> hdrPreviewBmp
                    else -> preview
                }
                when {
                    bmp != null -> Image(bmp.asImageBitmap(), "预览", Modifier.fillMaxSize().graphicsLayer(scaleX = scaleAnim.value, scaleY = scaleAnim.value, translationX = panAnim.value.x, translationY = panAnim.value.y), contentScale = ContentScale.Fit)
                    engineError != null -> Text(engineError ?: "", color = Ios.red, fontSize = 11.sp, modifier = Modifier.padding(16.dp))
                    else -> CircularProgressIndicator(color = Orange)
                }
                // [r13] 长按看原图：原来按下去画面直接换成原图，没有任何提示 ——
                // 手指挡住的地方看不出变化时，用户会以为是没反应/卡了。
                // 左上角给一枚玻璃小标签，90ms 淡入（抬手 140ms 淡出，出得比进得快是 iOS 惯例）。
                // 用全限定名调用：这里同时有 BoxScope 和 ColumnScope 两个隐式接收者，
                // 裸写 AnimatedVisibility 会被解析成 ColumnScope 的那个扩展。
                androidx.compose.animation.AnimatedVisibility(
                    visible = showOriginal && photoBmp != null,
                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                    enter = fadeIn(tween(90)), exit = fadeOut(tween(140)),
                ) {
                    Box(Modifier.clip(RoundedCornerShape(16.dp)).background(Ios.glassBar)
                        .padding(horizontal = 11.dp, vertical = 5.dp)) {
                        Text("原图 · 松手返回成片", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
                // 预览 HDR 开关（iOS 玻璃胶囊，默认关）
                Box(Modifier.align(Alignment.TopEnd).padding(10.dp).clip(RoundedCornerShape(16.dp))
                    .background(Ios.glassBar)
                    .iosTap(pressScale = 0.94f, pressDim = 0.8f, haptic = true) { previewHdr = !previewHdr }
                    .padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (previewHdr) "● HDR" else "○ HDR", color = if (previewHdr) Orange else Ios.label2, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (progress.any { it.active } || progress.any { !it.done } && session != 0L) {
                // [r13] 原来这里是 5 组「●/◐/○ + 8sp 小字」，横向 SpaceEvenly 摊满一行 ——
                // 8sp 的汉字几乎读不出来，而且 5 列文字宽度不一，整行是"抖"的。
                // 改成 Apple 常用的做法：一行状态文字（当前阶段 + 进度计数）+ 一条 2dp 细进度条，
                // 信息量不减（还多了当前在做哪一步），占的高度反而更小，也不再左右跳。
                val doneN = progress.count { it.done }
                val activeLabel = progress.firstOrNull { it.active }?.label
                    ?: progress.firstOrNull { !it.done }?.label ?: ""
                val frac by animateFloatAsState(
                    if (progress.isEmpty()) 0f else doneN.toFloat() / progress.size,
                    fluidSpec(reduceMotion), label = "washFrac")
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("冲洗中 · $activeLabel", color = Ios.orangeLight, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                        Text("$doneN/${progress.size}", color = Ios.label2, fontSize = 11.sp)
                    }
                    Spacer(Modifier.height(5.dp))
                    Box(Modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(1.dp)).background(Ios.label4)) {
                        Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(Orange))
                    }
                }
            }
            status?.let { Text(it, color = Ios.label2, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp)) }
            Text("${labelOf(filmVariant)} · ${if (scanFilm) "直扫底片" else labelOf(printVariant)}", color = Ios.label2, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            // 下半部分大框 = 内容区（胶片/相纸 + 格式/配光），统一圆角普通表面卡片
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(18.dp)).background(Ios.panel)) {
                // iOS 分段控制（图二参考）：选中=白底黑字圆角胶囊，未选中=深色圆角灰字
                SegmentedControl(
                    selected = tab,
                    options = listOf("胶片与相纸" to 0, "格式" to 1),
                    onSelect = { tab = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)
                )
                // 内容区固定高度 + 瞬时切换：消除 Crossfade 新旧内容并存导致的"高度抖动/预览框被压"
                Box(Modifier.fillMaxWidth().height(320.dp)) {
                    when (tab) {
                        0 -> FilmPaperTab(
                            thumbCache = thumbCache, fallbackBmp = photoBmp,
                            section = section, onSection = { section = it; thumbReq++ },
                            filmVariant = filmVariant, onFilmVariant = { filmVariant = it; renderTick++ },
                            printVariant = printVariant,
                            // 点相纸 = 明确要印这张相纸，于是关掉直扫底片（上游同规则）
                            onPrintVariant = { printVariant = it; if (scanFilm) scanFilm = false; renderTick++ },
                            scanFilm = scanFilm, onScanFilm = { scanFilm = it; renderTick++ },
                            exposureEv = exposureEv, onEvChange = { exposureEv = it }, onEvCommit = { renderTick++ },
                            reduceMotion = reduceMotion,
                        )
                        1 -> FormatTab(
                            formatIdx = formatIdx, onFormat = { formatIdx = it; renderTick++ },
                            antihalationRemoved = antihalationRemoved, onAntihalation = { antihalationRemoved = it; renderTick++ },
                            halation = halationAmount, onHalationChange = { halationAmount = it }, onHalationCommit = { renderTick++ },
                            grain = grainAmount, onGrainChange = { grainAmount = it }, onGrainCommit = { renderTick++ },
                            overscanActive = overscanActive, onOverscanActive = { on ->
                                // 开启片边时按当前照片比例自动匹配最接近的 gate 格式，避免照片被大量裁切破坏画面
                                if (on) { overscanFormat = osBestFormat(sourceW, sourceH); forceNoOverscan = false }
                                overscanActive = on; renderTick++
                            },
                            overscanFormat = overscanFormat, onOverscanFormat = {
                                // [r5] 换片幅就把"临时省略边码文字"撤销：上一片幅卡住不代表这一片幅也卡
                                forceNoEdgeText = false
                                overscanFormat = it; renderTick++
                            },
                            overscanFog = overscanFog, onOverscanFog = { overscanFog = it }, onOverscanFogCommit = { renderTick++ },
                            overscanLeaks = overscanLeaks, onOverscanLeaks = { overscanLeaks = it }, onOverscanLeaksCommit = { renderTick++ },
                            overscanGate = overscanGate, onOverscanGate = { overscanGate = it; renderTick++ },
                            overscanHoles = overscanHoles, onOverscanHoles = { overscanHoles = it; renderTick++ },
                            overscanCarrier = overscanCarrier, onOverscanCarrier = { overscanCarrier = it; renderTick++ },
                            overscanEdgeText = overscanEdgeText,
                            onOverscanEdgeText = { if (it) forceNoEdgeText = false; overscanEdgeText = it; renderTick++ },
                            onReseed = { overscanCameraSeed = 1 + (Math.random() * 1e6).toInt(); overscanFrameSeed = 1 + (Math.random() * 1e6).toInt(); renderTick++ },
                            dateBack = dateBack, onDateBack = { dateBack = it }, onDateBackCommit = { renderTick++ },
                            // [r11 第 3 批] 片边/日期补充
                            edgeExtra = EdgeExtraCfg(
                                fNumber = overscanFNumber, frameNumber = overscanFrameNumber,
                                insetX = dateInsetX, insetY = dateInsetY,
                            ),
                            onEdgeExtra = { e ->
                                overscanFNumber = e.fNumber; overscanFrameNumber = e.frameNumber
                                dateInsetX = e.insetX; dateInsetY = e.insetY
                            },
                            onEdgeExtraCommit = { renderTick++ },
                            // [r11 第 2 批] 几何。滑杆拖动只改值，松手才渲染。
                            cropRatioIdx = cropRatioIdx, onCropRatio = { cropRatioIdx = it; renderTick++ },
                            rotationDeg = rotationDeg, onRotation = { rotationDeg = it },
                            onRotationCommit = { renderTick++ },
                            quarterTurns = quarterTurns, onQuarterTurns = { quarterTurns = it; renderTick++ },
                            flipH = flipH, onFlipH = { flipH = it; renderTick++ },
                            flipV = flipV, onFlipV = { flipV = it; renderTick++ },
                            // [r11 第 1 批] 暗房 / 相机：状态仍是各自独立的 var，这里组装成
                            // Cfg 传进去，回调再写回 —— 不重构成大对象，避免动到已有渲染逻辑。
                            darkroom = DarkroomCfg(
                                exposure = printExposure, yShift = yFilterShift, mShift = mFilterShift,
                                preflash = preflashExposure, glare = glareAmount,
                                dirCouplers = dirCouplersAmount, halationScatter = halationScatter,
                            ),
                            onDarkroom = { d ->
                                printExposure = d.exposure; yFilterShift = d.yShift; mFilterShift = d.mShift
                                preflashExposure = d.preflash; glareAmount = d.glare
                                dirCouplersAmount = d.dirCouplers; halationScatter = d.halationScatter
                            },
                            onDarkroomCommit = { renderTick++ },
                            camera = CameraCfg(
                                filter = cameraFilter, aeMethod = autoExposureMethod, lensBlur = lensBlurUm,
                            ),
                            onCamera = { c ->
                                cameraFilter = c.filter; autoExposureMethod = c.aeMethod; lensBlurUm = c.lensBlur
                            },
                            onCameraCommit = { renderTick++ },
                            reduceMotion = reduceMotion,
                        )
                    }
                }
            }
            var showMore by remember { mutableStateOf(false) }
            // 底部工具栏 = 控制层，圆角毛玻璃卡片（与顶栏/按钮统一圆角语言）
            //
            // [r13] 三个工具从文字字形换成矢量图标 + 44dp 触控区；「导出」按钮加按下微缩。
            // 原来「↺」离左边缘只有 16dp、图标本身可点面积 20dp 见方，是全界面最难点中的地方。
            Box(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 8.dp)) {
                Row(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(18.dp)).background(Ios.glassBar).padding(start = 6.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                ToolButton(Glyph.Undo, label = "重置参数") {
                    exposureEv = 0f; halationAmount = 1f; grainAmount = 1f; antihalationRemoved = false; formatIdx = 2
                    renderTick++
                    // 缩放/平移归位（流体）
                    animScope.launch { scaleAnim.snapTo(1f); panAnim.snapTo(Offset.Zero) }
                }
                ToolButton(Glyph.More, label = "更多") { showMore = true }
                ToolButton(Glyph.Copy, label = "复制成片") {
                    val bmp = preview
                    if (bmp != null) {
                        val r = Exporter.encodeAndSave(ctx, bmp, ExportFormat.PNG, "sRGB", 100, true, "copy", "Deyva 复制")
                        status = if (r.first) "已复制一份到相册" else "复制失败"
                    } else status = "暂无成片可复制"
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.clip(RoundedCornerShape(14.dp)).background(if (session != 0L) Orange else Orange.copy(alpha = 0.35f))
                    .iosTap(pressScale = 0.96f, pressDim = 0.88f) { if (session != 0L) showExport = true }
                    .padding(horizontal = 28.dp, vertical = 12.dp)) {
                    Text("导出", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                }
            }
            if (showMore) {
                AlertDialog(onDismissRequest = { showMore = false }, containerColor = Ios.panelRaised,
                    title = { Text("更多", color = Color.White, fontSize = 15.sp) },
                    text = {
                        Column {
                            // 分享当前成片（把预览编码为 JPEG 走系统分享）
                            // [r13] 四个菜单项改成 46dp 整行、左对齐、发丝分隔线（iOS 动作表的样子）。
                            // 原来是一串 13sp 的裸文字，行高只有 ~32dp、左侧缩进也不一致。
                            MenuRow("分享当前成片") {
                                showMore = false
                                val p = preview
                                if (p == null) { status = "还没有可分享的成片，请先冲洗照片"; return@MenuRow }
                                Thread {
                                    runCatching {
                                        val f = File(ctx.cacheDir, "share_${System.currentTimeMillis()}.jpg")
                                        val bos = ByteArrayOutputStream()
                                        p.compress(Bitmap.CompressFormat.JPEG, 95, bos)
                                        FileOutputStream(f).use { it.write(bos.toByteArray()) }
                                        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
                                        val itn = Intent(Intent.ACTION_SEND).apply {
                                            type = "image/jpeg"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        runCatching { ctx.startActivity(Intent.createChooser(itn, "分享成片")) }
                                            .onFailure { e -> Diagnostics.log("share", "分享启动失败: ${e.message}") }
                                    }.onFailure { e -> Diagnostics.log("share", "分享编码失败: ${e.message}") }
                                }.start()
                                status = "正在准备分享成片…"
                            }
                            MenuDivider()
                            // [r11] 配方落盘：起名 → 存 filesDir/recipes.json（原来只写内存字符串）
                            MenuRow("保存配方…") {
                                showMore = false
                                showSaveRecipe = true
                            }
                            MenuDivider()
                            // [r11] 我的配方：应用 / 改名 / 删除；进入前重读一次，避免多入口时列表陈旧
                            MenuRow("我的配方（${recipes.size}）") {
                                showMore = false
                                recipes = RecipeStore.load(ctx)
                                showRecipeList = true
                            }
                            MenuDivider()
                            MenuRow("关于 Deyva") {
                                showMore = false
                                status = "Deyva v0.8.93 · 移植自开源 spektrafilm 光谱物理引擎 · GPL-3.0"
                            }
                        }
                    },
                    confirmButton = { TextButton({ showMore = false }) { Text("关闭", color = Orange) } })
            }
        }
    }

    // ===== 配方对话框（r11 第 0 批）=====
    if (showSaveRecipe) {
        SaveRecipeDialog(
            defaultName = "${labelOf(filmVariant)} + ${labelOf(printVariant)}",
            onDismiss = { showSaveRecipe = false },
            onSave = { name ->
                val rec = RecipeStore.add(ctx, name, recipeSnapshot())
                recipes = RecipeStore.load(ctx)
                showSaveRecipe = false
                status = if (rec != null) "已保存配方「${rec.name}」" else "保存配方失败（详见日志）"
            },
        )
    }
    if (showRecipeList) {
        RecipeListDialog(
            recipes = recipes,
            onDismiss = { showRecipeList = false },
            onApply = { r ->
                status = if (applyRecipe(r.snapshot)) "已应用配方「${r.name}」" else "配方数据损坏，未应用"
                showRecipeList = false
            },
            onRename = { r -> recipeRenameTarget = r },
            onDelete = { r ->
                RecipeStore.remove(ctx, r.id)
                recipes = RecipeStore.load(ctx)
                status = "已删除配方「${r.name}」"
            },
        )
    }
    recipeRenameTarget?.let { r ->
        RenameRecipeDialog(
            current = r.name,
            onDismiss = { recipeRenameTarget = null },
            onRename = { nn ->
                RecipeStore.rename(ctx, r.id, nn)
                recipes = RecipeStore.load(ctx)
                recipeRenameTarget = null
                status = "配方已改名为「$nn」"
            },
        )
    }

    if (showExport) {
        AlertDialog(onDismissRequest = { if (!exporting) showExport = false }, containerColor = Ios.panelRaised,
            title = { Text(if (exporting) "正在导出" else "导出", color = Color.White, fontSize = 16.sp) },
            text = {
                if (exporting) {
                    // 导出过程 = 控制层，玻璃卡片；Apple 式：一条整体线性进度条平滑推进 + 当前阶段文字 + 步骤静态状态（不再各自转圈错位）
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Ios.glassBar).padding(vertical = 16.dp)) {
                        Text(exportInfo, color = Ios.label2, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp))
                        Spacer(Modifier.height(16.dp))
                        // 整体进度：圆角线性条，进度=已完成步数/总步数，平滑滑动（确定性进度，替代多个 spinner）
                        val doneN = progress.count { it.done }
                        val frac by animateFloatAsState(if (progress.isEmpty()) 0f else doneN.toFloat() / progress.size, fluidSpec(reduceMotion))
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Ios.panelRaised)) {
                            Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).fillMaxHeight().background(Orange))
                        }
                        Spacer(Modifier.height(10.dp))
                        // 当前阶段：只说正在做哪一步，不用转圈
                        val cur = progress.firstOrNull { it.active }?.label
                        val allDone = doneN == progress.size
                        Text(if (allDone) "已完成" else "正在${cur ?: "冲洗"}…",
                            color = if (allDone) Ios.blue else Ios.orangeLight, fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 16.dp))
                        Spacer(Modifier.height(12.dp))
                        // 步骤静态状态链：✓ 完成 / ● 当前 / ○ 未到（无转圈，一眼看清到哪一步）
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            progress.forEach { s ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(if (s.done) "✓" else if (s.active) "●" else "○",
                                        color = if (s.done) Orange else if (s.active) Ios.orangeLight else Ios.label4,
                                        fontSize = 13.sp, fontWeight = if (s.done || s.active) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal)
                                    Spacer(Modifier.height(5.dp))
                                    Text(s.label, color = if (s.done) Ios.label2 else if (s.active) Ios.orangeLight else Ios.label4, fontSize = 9.sp)
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        val ok = exportOk
                        when (ok) {
                            true -> Text("已加入${if (exportInfo.contains("照片")) "“照片”" else "文件"}。", color = Ios.label2, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp))
                            false -> Text("导出失败，请点“诊断”导出日志。", color = Ios.red, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp))
                            else -> {}
                        }
                    }
                } else {
                    Column {
                        ExportPanel(
                            imgName = "IMG_${System.currentTimeMillis() / 1000 % 100000}", sourceW = sourceW, sourceH = sourceH,
                            // [r11 第 4 批] 命名 token 的三份取值。直扫底片时相纸位写 film-scan：
                            // 那份文件确实没有经过相纸，名字里不该出现纸名。
                            srcName = srcName, filmName = labelOf(filmVariant),
                            printName = if (scanFilm) "film-scan" else labelOf(printVariant),
                            onExport = { fmt, color, sizeL, q, saveDest, stem, onDone ->
                                val eng = engine; val sess = session
                                if (eng == null || sess == 0L) { status = "引擎未就绪，无法导出"; onDone(); return@ExportPanel }
                                exporting = true; exportOk = null
                                exportInfo = "$stem.${fmt.ext}"
                                Thread {
                                    try {
                                        Diagnostics.log("export", "开始导出 fmt=${fmt.label} color=$color size=$sizeL q=$q dest=$saveDest stem=$stem")
                                        // [r5] 导出原来在裸线程里直接用主会话渲染，与预览渲染并发跑在
                                        // 同一个 VkDevice 上（GPU 挂起的一个来源）。收进闸门串行执行。
                                        val full = withEngineGate(60000L, "export full") {
                                            eng.setParams(sess, "{\"output_color_space\":\"$color\",\"output_cctf_encoding\":true}")
                                            setStep(1, true, false); setStep(2, false, true)
                                            eng.renderToBitmap(sess, "full")
                                        }
                                        if (full == null) { Diagnostics.log("export", "full 渲染失败 ${eng.lastError()}"); exportOk = false; status = "导出失败：全尺寸渲染失败"; onDone(); return@Thread }
                                        setStep(2, true, false); setStep(3, false, true)
                                        Diagnostics.log("export", "full 渲染 ${full.width}x${full.height}")
                                        var out = full
                                        // ---- Ultra HDR JPEG：全尺寸，主图=SDR 渲染（Lightroom 高光恢复派生 gain map，无需 EDR 双渲染）----
                                        var hdrBytes: ByteArray? = null
                                        if (fmt == ExportFormat.UHDR_JPEG) {
                                            Diagnostics.log("export", "HDR JPEG: libultrahdr 兼容 gain map 次图内嵌 XMP 元数据（无 EDR 双渲染）peak=4.0 knee=0.5 recTop=0.85")
                                            runCatching {
                                                val hb = UltraHdrJpeg.encode(full, full.width, full.height, q)
                                                hdrBytes = hb
                                                Diagnostics.log("export", "HDR JPEG 封装 ${full.width}x${full.height} bytes=${hb.size}")
                                            }.onFailure { e -> Diagnostics.log("export", "HDR JPEG 编码异常 ${e.message}") }
                                            if (hdrBytes == null) { exportOk = false; status = "导出失败：HDR 数据获取失败"; onDone(); return@Thread }
                                        }
                                        if (sizeL != "全尺寸" && hdrBytes == null) {
                                            val targetEdge = sizeL.toInt()
                                            if (maxOf(out.width, out.height) > targetEdge) {
                                                val s = targetEdge.toFloat() / maxOf(out.width, out.height)
                                                out = Bitmap.createScaledBitmap(out, (out.width * s).toInt(), (out.height * s).toInt(), true)
                                            }
                                        }
                                        setStep(3, true, false); setStep(4, false, true)
                                        // [r11 第 4 批] 文件名由命名 token 拼出来（原片名/胶片/相纸/日期），
                                        // 不再是 "IMG_秒数"。重名时 Exporter 会在文件目录里自动加 _2，
                                        // 相册那边由 MediaStore 自己去重 —— 都不会静默覆盖上一张。
                                        val name = stem
                                        // [r11 第 4 批] 配方详情 + 继承的拍摄信息，两条保存路径共用
                                        // （共享出去的也是成片，凭什么不带 EXIF）。EXIF 是旁路信息，
                                        // 永远不进引擎；读不到源片就退回"只写成片标签"的老行为。
                                        val nowS = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date())
                                        val meta = buildString {
                                            append("胶片: ${labelOf(filmVariant)}")
                                            append(if (scanFilm) " · 直扫底片（未经相纸）" else " · 相纸: ${labelOf(printVariant)}")
                                            append("\n曝光: ${"%.1f".format(exposureEv)} EV")
                                            append("\n颗粒: ${"%.2f".format(grainAmount)}×")
                                            append("\n光晕: ${"%.2f".format(halationAmount)}×")
                                            append("\n移除防光晕层: ${if (antihalationRemoved) "是" else "否"}")
                                            append("\n色彩: $color")
                                            append("\n尺寸: ${out.width}×${out.height}")
                                            append("\n冲洗于: $nowS")
                                        }
                                        val srcExif = ExifInherit.read(ctx, srcUri)
                                        Diagnostics.log("export", "继承源片 EXIF ${srcExif.size} 条 ${srcExif.keys.take(6)}")
                                        if (saveDest == 2) {
                                            // 共享：编码到缓存文件后调系统分享，不落相册/文件
                                            val f = File(ctx.cacheDir, "$name.${fmt.ext}")
                                            val hb = hdrBytes
                                            val ok = runCatching {
                                                val bytes = hb ?: (Exporter.encodeBytes(out, fmt, color, q, meta, srcExif)
                                                    ?: error("编码失败"))
                                                FileOutputStream(f).use { it.write(bytes) }
                                            }.isSuccess
                                            setStep(4, true, false)
                                            Diagnostics.log("export", "共享编码 ok=$ok 实际格式=${fmt.ext} ${out.width}x${out.height}")
                                            if (ok) {
                                                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
                                                val itn = Intent(Intent.ACTION_SEND).apply {
                                                    type = if (fmt == ExportFormat.JPEG || fmt == ExportFormat.UHDR_JPEG) "image/jpeg" else if (fmt == ExportFormat.PNG) "image/png" else "image/tiff"
                                                    putExtra(Intent.EXTRA_STREAM, uri)
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                runCatching { ctx.startActivity(Intent.createChooser(itn, "分享成片")) }
                                                    .onFailure { e -> Diagnostics.log("export", "分享启动失败: ${e.message}") }
                                                exportInfo = "$name.${fmt.ext} · ${out.width}×${out.height} · $color · 已打开分享"
                                            }
                                            exportOk = ok
                                            status = if (ok) "已导出成片（${fmt.label}·${out.width}×${out.height}）" else "导出失败"
                                        } else {
                                            val hb2 = hdrBytes
                                            if (hb2 != null) {
                                                val ok = Exporter.saveBytes(ctx, hb2, fmt.ext, saveDest == 0, name)
                                                setStep(4, true, false)
                                                Diagnostics.log("export", "保存(HDR) ok=$ok ${out.width}x${out.height}")
                                                exportInfo = "$name.${fmt.ext} · ${out.width}×${out.height} · HDR JPEG · 已存入${if (saveDest == 0) "“照片”" else "“文件”"}"
                                                exportOk = ok
                                                status = if (ok) "已导出 HDR JPEG（${out.width}×${out.height}）" else "导出失败"
                                            } else {
                                                val (ok, actualExt) = Exporter.encodeAndSave(ctx, out, fmt, color, q, saveDest == 0, name, meta, srcExif)
                                                setStep(4, true, false)
                                                Diagnostics.log("export", "保存 ok=$ok 实际格式=$actualExt ${out.width}x${out.height}")
                                                val dest = if (saveDest == 0) "照片" else "文件"
                                                exportInfo = "$name.$actualExt · ${out.width}×${out.height} · $color · 已存入“$dest”"
                                                exportOk = ok
                                                status = if (ok) "已导出成片（${fmt.label}→${actualExt}·${out.width}×${out.height}）" else "导出失败"
                                            }
                                        }
                                        runCatching { eng.setParams(sess, "{\"output_color_space\":\"sRGB\",\"output_cctf_encoding\":true}") }
                                    } catch (e: Exception) {
                                        Diagnostics.log("export", "异常 ${e.message}")
                                        exportOk = false; status = "导出失败：${e.message}"
                                    } finally { onDone() }
                                }.start()
                            },
                            onClose = { showExport = false },
                        )
                    }
                }
            },
            confirmButton = { if (exporting) TextButton({ showExport = false; exporting = false }) { Text("完成", color = Orange) } },
            dismissButton = { if (!exporting) TextButton({ showExport = false }) { Text("取消", color = Ios.label2) } })
    }

    if (showLog) {
        val eng = engine
        val text = remember(eng) {
            buildString {
                append("==== 引擎能力 ====\n").append(eng?.capabilities ?: "(未创建)").append("\n\n")
                append("==== 参数 Schema ====\n").append(eng?.paramsSchema ?: "").append("\n\n")
                append("==== 运行日志 ====\n").append(Diagnostics.dump())
            }
        }
        AlertDialog(onDismissRequest = { showLog = false }, containerColor = Ios.panelRaised,
            title = { Text("诊断日志", color = Color.White, fontSize = 16.sp) },
            text = { Text(text, color = Ios.blue, fontSize = 8.sp, modifier = Modifier.verticalScroll(rememberScrollState()).heightIn(max = 420.dp)) },
            confirmButton = { TextButton({
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("spektra_log", text)); showLog = false; status = "诊断日志已复制，请粘贴发给开发者"
            }) { Text("复制全文", color = Orange) } },
            dismissButton = { TextButton({ showLog = false }) { Text("关闭", color = Ios.label2) } })
    }
    if (showGallery) GalleryPage(onClose = { showGallery = false })

    DisposableEffect(Unit) { onDispose { val e = engine; if (session != 0L) e?.sessionRelease(session); e?.destroy() } }
}

fun labelOf(variantId: String): String =
    (FILM_GROUPS + PRINT_GROUPS).firstOrNull { g -> g.variants.any { it.id == variantId } }?.variants?.firstOrNull { it.id == variantId }?.label ?: variantId

@Composable
fun TopNav(tab: Int, onPickPhoto: () -> Unit, onDevelop: () -> Unit, onEdit: () -> Unit, onDiagnose: () -> Unit, onGallery: () -> Unit) {
    // 顶部导航 = 控制层，圆角毛玻璃卡片（与内部圆角按钮统一圆角语言，符合 iOS 悬浮玻璃栏）
    //
    // [r13] 三处手感问题一次修掉：
    //  1. 触控区：原来是 13~16sp 的裸 Text 直接 clickable，实际可点高度只有 ~20dp，
    //     Apple 最小 44dp —— 拇指点"编辑"经常点到预览图上。现在每个入口包一层 44dp 高的
    //     Box（宽度按文字自然宽度 + 水平内边距），视觉位置不变、可点面积翻倍。
    //  2. 按下反馈：改成 iOS 导航栏那种"整块变暗"，没有 Material 涟漪。
    //  3. 主/次分层：照片·冲洗·编辑是主操作（16sp），相册·诊断是次操作（13sp），
    //     组间距由 12dp 收到 6dp + 组间 16dp，右手拇指不用横跨整条栏。
    Column(Modifier.fillMaxWidth().padding(start = 10.dp, top = 8.dp, end = 10.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(18.dp)).background(Ios.glassBar).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            NavText("照片", Color.White, 16.sp, FontWeight.Normal) { onPickPhoto() }
            Spacer(Modifier.width(2.dp))
            NavText("冲洗", if (tab == 0) Orange else Color.White, 16.sp,
                if (tab == 0) FontWeight.Bold else FontWeight.Normal) { onDevelop() }
            NavText("编辑", if (tab == 1) Orange else Color.White, 16.sp,
                if (tab == 1) FontWeight.Bold else FontWeight.Normal) { onEdit() }
            Spacer(Modifier.weight(1f))
            NavText("相册", Orange, 13.sp, FontWeight.Medium) { onGallery() }
            NavText("诊断", Ios.label2, 13.sp, FontWeight.Normal) { onDiagnose() }
        }
    }
}

// 顶栏里的一个文字入口：44dp 高触控区 + 按下变暗（不缩，和 iOS 导航栏文字按钮一致）
@Composable
private fun NavText(
    label: String, color: Color, size: androidx.compose.ui.unit.TextUnit, weight: FontWeight,
    onClick: () -> Unit,
) {
    Box(
        Modifier.height(44.dp).clip(RoundedCornerShape(10.dp))
            .iosTap(pressDim = 0.45f) { onClick() }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = color, fontSize = size, fontWeight = weight)
    }
}

// 底栏里的一个图标按钮：44×44 触控区 + 按下微缩 + 无障碍标签
// （图标是 Canvas 画的，读屏软件拿不到名字，所以必须显式给 contentDescription）
@Composable
private fun ToolButton(glyph: Glyph, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape)
            .iosTap(pressScale = 0.92f, pressDim = 0.55f) { onClick() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(glyph, Color.White, 22.dp)
    }
}

// 「更多」菜单里的一行（r13）：46dp 整行、左对齐、按下整行变暗 —— iOS 动作表的标准形态
@Composable
private fun MenuRow(label: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(46.dp)
            .iosTap(pressDim = 0.5f) { onClick() }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(label, color = Ios.label1, fontSize = 15.sp)
    }
}

// 菜单行之间的发丝线（8% 白，和 iOS 分隔线强度接近；两端留 4dp 缩进）
@Composable
private fun MenuDivider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(1.dp).background(Color.White.copy(alpha = 0.08f)))
}

@Composable
fun FilmPaperTab(
    thumbCache: Map<String, Bitmap>, fallbackBmp: Bitmap?,
    section: Int, onSection: (Int) -> Unit,
    filmVariant: String, onFilmVariant: (String) -> Unit,
    printVariant: String, onPrintVariant: (String) -> Unit,
    scanFilm: Boolean, onScanFilm: (Boolean) -> Unit,
    exposureEv: Float, onEvChange: (Float) -> Unit, onEvCommit: () -> Unit,
    reduceMotion: Boolean,
) {
    // section = 0 胶片, 1 相纸；series 为当前选中的品牌系列（“全部”显示该 tab 下所有型号）
    var series by remember { mutableStateOf("全部") }
    val groups = if (section == 0) FILM_GROUPS else PRINT_GROUPS
    val activeVariant = if (section == 0) filmVariant else printVariant
    val variants = if (series == "全部") groups.flatMap { it.variants }
                    else groups.firstOrNull { it.name == series }?.variants ?: emptyList()
    Column(Modifier.fillMaxWidth().fillMaxHeight().background(Ios.panel).padding(vertical = 3.dp)) {
        // 胶片·全部 / 相纸·全部 分段控制（对齐 iOS 截图：选中白底黑字胶囊、未选中深色灰字）
        SegmentedControl(
            selected = section,
            options = listOf("胶片·全部" to 0, "相纸·全部" to 1),
            onSelect = { onSection(it); series = "全部" },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
            reduceMotion = reduceMotion,
        )
        // 品牌系列 chips（第三层分组）——胶囊式，字号加大、点按区加大，避免误触
        // [r13] 加按下反馈 + 轻触觉：此前点 chip 毫无反馈，只有画面变化，很容易重复点。
        LazyRow(Modifier.padding(top = 6.dp), contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Box(Modifier.iosTap(pressScale = 0.95f, pressDim = 0.85f, haptic = true) { series = "全部" }
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (series == "全部") Orange else Ios.panel)
                    .padding(horizontal = 16.dp, vertical = 9.dp)) {
                    Text("全部", color = if (series == "全部") Color.White else Ios.label2, fontSize = 13.sp,
                         fontWeight = if (series == "全部") androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal)
                }
            }
            items(groups, key = { it.name }) { g ->
                Box(Modifier.iosTap(pressScale = 0.95f, pressDim = 0.85f, haptic = true) { series = g.name }
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (series == g.name) Orange else Ios.panel)
                    .padding(horizontal = 16.dp, vertical = 9.dp)) {
                    Text(g.name, color = if (series == g.name) Color.White else Ios.label2, fontSize = 13.sp,
                         fontWeight = if (series == g.name) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal)
                }
            }
        }
        // 型号网格缩略图（厚片 + 型号名）—— weight 占满剩余空间，给预览框更多位置；滑杆固定在底部
        if (variants.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("该系列暂无型号", color = Ios.label2, fontSize = 12.sp)
            }
        } else {
            Box(Modifier.weight(1f)) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    contentPadding = PaddingValues(bottom = 2.dp)
                ) {
                items(variants, key = { it.id }) { v ->
                    val sel = v.id == activeVariant
                    // 关键：按 section 路由——胶片区点胶片(→film_stock)，相纸区点相纸(→print_stock)
                    val onClick = { if (section == 0) onFilmVariant(v.id) else onPrintVariant(v.id) }
                    // 选中态用弹簧动画：背景色、描边宽度、轻微放大（流体、可中断；reduceMotion 时降级）
                    val bg by animateColorAsState(if (sel) Ios.panelRaised else Ios.panel, fluidSpec(reduceMotion))
                    val borderW by animateDpAsState(if (sel) 1.5.dp else 0.dp, fluidSpec(reduceMotion))
                    val borderC by animateColorAsState(if (sel) Orange else Color.Transparent, fluidSpec(reduceMotion))
                    // 选中"弹起"是位移动画，用带一点过冲的 livelySpec；描边/底色用临界阻尼，不能抖
                    val cardScale by animateFloatAsState(if (sel) 1.06f else 1f, livelySpec(reduceMotion))
                    Column(
                        Modifier.padding(3.dp)
                            // [r13] 按压层放在最外层：这样整张卡（含底色/描边）一起被按下去，而不是只有缩略图缩
                            .iosTap(pressScale = 0.95f, pressDim = 0.9f, haptic = true, onClick = onClick)
                            .clip(RoundedCornerShape(12.dp)).graphicsLayer { scaleX = cardScale; scaleY = cardScale }
                            .background(bg)
                            .border(borderW, borderC, RoundedCornerShape(12.dp))
                            .padding(5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // key 与渲染一致：胶片区=「胶片@当前相纸」，相纸区=「当前胶片@相纸」，保证缩略图反映当前组合
                        Thumb(thumbCache, fallbackBmp, if (section == 0) "${v.id}@$printVariant" else "$filmVariant@${v.id}", 52)
                        Spacer(Modifier.height(3.dp))
                        // [r13] 9sp → 10sp：9sp 的汉字在 4 列网格里几乎只能靠猜，10.5sp 是下限
                        Text(v.label, color = if (sel) Orange else Color.White, fontSize = 10.sp, lineHeight = 12.sp,
                             maxLines = 1, textAlign = TextAlign.Center)
                    }
                }
            }
            // 底部渐变淡出遮罩：被裁剪的残行柔和隐去，不再硬切
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(44.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Ios.panel))))
        }
        }
        // [r11 第 4 批] 直扫底片（上游「No Print Profile」）：跳过印相纸，直接看冲好的
        // 底片（负片带橙色片基 mask，反转片是正像）。只在相纸页给入口 —— 它替代的正是
        // 相纸这一格；点任一相纸即自动关闭（上游 selectPrintStock 里也是 p.scanFilm=false），
        // 所以它不构成独立于「胶片 × 相纸」之外的第五层状态。
        if (section == 1) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("直扫底片 No Print", color = Color.White, fontSize = 12.sp)
                    Text(if (scanFilm) "正在看底片本身 · 点任一相纸即关闭" else "跳过相纸，直接看冲好的底片",
                        color = if (scanFilm) Orange else Ios.label2, fontSize = 10.sp)
                }
                Switch(checked = scanFilm, onCheckedChange = onScanFilm)
            }
        }
        // 胶片曝光滑杆 —— 固定贴在底部，缩略图网格用尽上方空间（苹果式刻度条：当前刻度上浮 + 跨刻度震动）
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 0.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("胶片曝光", color = Color.White, fontSize = 12.sp)
            Spacer(Modifier.weight(1f)); Text("%.1f EV".format(exposureEv), color = Color.White, fontSize = 12.sp)
        }
        TickerSlider(value = exposureEv, onValueChange = onEvChange, onValueChangeFinished = onEvCommit,
            valueRange = -3f..3f, snapStep = 0.25f, majorStep = 1f, reduceMotion = reduceMotion,
            default = 0f,
            modifier = Modifier.padding(horizontal = 14.dp))
    }
}

@Composable
fun Thumb(cache: Map<String, Bitmap>, fallback: Bitmap?, id: String, edge: Int) {
    val bmp = cache[id]
    // 方形框 + centerCrop：取照片中间局部放大填满，避免整张图缩进小框后颜色糊成一团；
    // 这样每种胶片/相纸在缩略图上的色调差异（中间主体区域）更明显，便于初学者分辨。
    val m = Modifier.width(edge.dp).height(edge.dp).clip(RoundedCornerShape(14.dp))
    if (bmp != null) Image(bmp.asImageBitmap(), id, m, contentScale = ContentScale.Crop)
    else if (fallback != null) Image(fallback.asImageBitmap(), id, m, contentScale = ContentScale.Crop)
    else Box(m.background(Ios.label4))
}

@Composable
fun FormatTab(
    formatIdx: Int, onFormat: (Int) -> Unit,
    antihalationRemoved: Boolean, onAntihalation: (Boolean) -> Unit,
    halation: Float, onHalationChange: (Float) -> Unit, onHalationCommit: () -> Unit,
    grain: Float, onGrainChange: (Float) -> Unit, onGrainCommit: () -> Unit,
    overscanActive: Boolean, onOverscanActive: (Boolean) -> Unit,
    overscanFormat: String, onOverscanFormat: (String) -> Unit,
    overscanFog: Float, onOverscanFog: (Float) -> Unit, onOverscanFogCommit: () -> Unit,
    overscanLeaks: Float, onOverscanLeaks: (Float) -> Unit, onOverscanLeaksCommit: () -> Unit,
    overscanGate: String, onOverscanGate: (String) -> Unit,
    overscanHoles: String, onOverscanHoles: (String) -> Unit,
    overscanCarrier: String, onOverscanCarrier: (String) -> Unit,
    overscanEdgeText: Boolean, onOverscanEdgeText: (Boolean) -> Unit,
    dateBack: DateBackCfg, onDateBack: (DateBackCfg) -> Unit, onDateBackCommit: () -> Unit,
    // [r11 第 3 批] 片边/日期补充：光圈、帧号、日期内缩
    edgeExtra: EdgeExtraCfg, onEdgeExtra: (EdgeExtraCfg) -> Unit, onEdgeExtraCommit: () -> Unit,
    // [r11 第 2 批] 几何：裁剪 / 拉直 / 转向 / 翻转（片边开启时整体锁住）
    cropRatioIdx: Int, onCropRatio: (Int) -> Unit,
    rotationDeg: Float, onRotation: (Float) -> Unit, onRotationCommit: () -> Unit,
    quarterTurns: Int, onQuarterTurns: (Int) -> Unit,
    flipH: Boolean, onFlipH: (Boolean) -> Unit,
    flipV: Boolean, onFlipV: (Boolean) -> Unit,
    // [r11 第 1 批] 暗房放大机 + 相机侧 + 胶片细节强度
    darkroom: DarkroomCfg, onDarkroom: (DarkroomCfg) -> Unit, onDarkroomCommit: () -> Unit,
    camera: CameraCfg, onCamera: (CameraCfg) -> Unit, onCameraCommit: () -> Unit,
    onReseed: () -> Unit,
    reduceMotion: Boolean,
) {
    Column(Modifier.fillMaxWidth().fillMaxHeight().verticalScroll(rememberScrollState()).background(Ios.panel).padding(vertical = 8.dp)) {
        Row(Modifier.padding(horizontal = 12.dp)) {
            FORMATS.forEachIndexed { i, f ->
                val active = i == formatIdx
                Column(Modifier.padding(end = 8.dp)
                    .iosTap(pressScale = 0.95f, pressDim = 0.85f, haptic = true) { onFormat(i) }
                    .border(if (active) 2.dp else 0.dp, if (active) Orange else Color.Transparent, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(f, color = if (active) Orange else Color.White, fontSize = 11.sp, textAlign = TextAlign.Center)
                }
            }
        }

        // ---- 画幅：裁剪 / 拉直 / 转向 / 翻转（r11 第 2 批）----
        // 片边开启时整段锁住：画框由片门比例决定，插入裁剪/旋转会让"先裁到片门"
        // 的前提失效（r1 画面破损的同一雷区）。上游 CropSection 也是这么锁的。
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Ios.label4)
        Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("画幅", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            if (overscanActive) Text("片边锁定中", color = Ios.label3, fontSize = 11.sp)
        }
        if (overscanActive) {
            Text("片边开启时画面按片门比例装框；关掉片边才能裁剪与拉直",
                color = Ios.label3, fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        } else {
            // 裁剪比例
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                CROP_RATIOS.forEachIndexed { i, (label, _) ->
                    val active = cropRatioIdx == i
                    Text(label, color = if (active) Orange else Color.White, fontSize = 12.sp,
                        modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (active) Ios.panelRaised else Color.Transparent)
                            .border(if (active) 1.dp else 0.dp, if (active) Orange else Color.Transparent, RoundedCornerShape(10.dp))
                            .iosTap(pressScale = 0.95f, pressDim = 0.85f, haptic = true) { onCropRatio(i) }
                            .padding(horizontal = 12.dp, vertical = 7.dp))
                }
            }
            // 拉直：±15° 够手机拍照用；computeCrop 会随角度自动收缩，四角不会拉伸
            Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("拉直", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                Text("%+.1f°".format(rotationDeg), color = Color.White, fontSize = 13.sp)
            }
            TickerSlider(
                value = rotationDeg, onValueChange = onRotation, onValueChangeFinished = onRotationCommit,
                valueRange = -15f..15f, snapStep = 0.5f, majorStep = 5f, reduceMotion = reduceMotion,
                default = 0f,
                modifier = Modifier.padding(horizontal = 12.dp))
            // 90° 转向
            Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("转向", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.width(12.dp))
                listOf(0 to "0°", 1 to "90°", 2 to "180°", 3 to "270°").forEach { (turns, label) ->
                    val active = quarterTurns == turns
                    Text(label, color = if (active) Orange else Color.White, fontSize = 12.sp,
                        modifier = Modifier.padding(end = 6.dp).clip(RoundedCornerShape(9.dp))
                            .background(if (active) Ios.panelRaised else Color.Transparent)
                            .border(if (active) 1.dp else 0.dp, if (active) Orange else Color.Transparent, RoundedCornerShape(9.dp))
                            .iosTap(pressScale = 0.95f, pressDim = 0.85f, haptic = true) { onQuarterTurns(turns) }
                            .padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
            Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("水平翻转", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                Switch(checked = flipH, onCheckedChange = onFlipH)
            }
            Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("垂直翻转", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                Switch(checked = flipV, onCheckedChange = onFlipV)
            }
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("移除防光晕层", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Switch(checked = antihalationRemoved, onCheckedChange = onAntihalation)
        }
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("颗粒", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f)); Text("%.2f×".format(grain), color = Color.White, fontSize = 13.sp)
        }
        TickerSlider(value = grain, onValueChange = onGrainChange, onValueChangeFinished = onGrainCommit,
            valueRange = 0f..2f, snapStep = 0.1f, majorStep = 0.5f, reduceMotion = reduceMotion,
            default = 1f,
            modifier = Modifier.padding(horizontal = 12.dp))
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("光晕", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f)); Text("%.2f×".format(halation), color = Color.White, fontSize = 13.sp)
        }
        TickerSlider(value = halation, onValueChange = onHalationChange, onValueChangeFinished = onHalationCommit,
            valueRange = 0f..4f, snapStep = 0.2f, majorStep = 1f, reduceMotion = reduceMotion,
            default = 1f,
            modifier = Modifier.padding(horizontal = 12.dp))

        // ---- 片边（Overscan，引擎真实实现）----
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Ios.label4)
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("片边 Overscan", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Switch(checked = overscanActive, onCheckedChange = onOverscanActive)
        }
        if (overscanActive) {
            // [r11 第 3 批] 从 6 种补到引擎全部 10 种（kFormats）。少了 4 种时，
            // osBestFormat 自动匹配可能选中 UI 上根本没有的格式，胶囊整排没有高亮项。
            // 比例都已在 osGateRatio / osFormatAspect 里写好，这里只是把入口放出来。
            val osFormats = listOf(
                "135", "135 Half", "135 宽幅",
                "120 6×4.5", "120 6×6", "120 6×7", "120 6×8", "120 6×9", "120 6×12", "120 6×17",
            )
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                osFormats.forEach { f ->
                    val active = overscanFormat == osFormatKey(f)
                    Text(f, color = if (active) Orange else Color.White, fontSize = 12.sp,
                        modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (active) Ios.panelRaised else Color.Transparent)
                            .border(if (active) 1.dp else 0.dp, if (active) Orange else Color.Transparent, RoundedCornerShape(10.dp))
                            .iosTap(pressScale = 0.95f, pressDim = 0.85f, haptic = true) { onOverscanFormat(osFormatKey(f)) }
                            .padding(horizontal = 12.dp, vertical = 7.dp))
                }
            }
            // 片边雾（卷筒边缘的雾化曝光）
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("片边雾 Edge Fog", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f)); Text("%.1f".format(overscanFog), color = Color.White, fontSize = 13.sp)
            }
            TickerSlider(value = overscanFog, onValueChange = onOverscanFog, onValueChangeFinished = onOverscanFogCommit,
                valueRange = 0f..4f, snapStep = 0.1f, majorStep = 1f, reduceMotion = reduceMotion,
                default = 1f,
                modifier = Modifier.padding(horizontal = 12.dp))
            // 漏光（卷筒漏光）
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("漏光 Light Leak", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f)); Text("%.1f".format(overscanLeaks), color = Color.White, fontSize = 13.sp)
            }
            TickerSlider(value = overscanLeaks, onValueChange = onOverscanLeaks, onValueChangeFinished = onOverscanLeaksCommit,
                valueRange = 0f..4f, snapStep = 0.1f, majorStep = 1f, reduceMotion = reduceMotion,
                default = 0f,
                modifier = Modifier.padding(horizontal = 12.dp))
            // 片门 / 齿孔 / 载体（开源 gate 族 / holes / carrier 枚举）
            OverscanSegRow("片门 Gate", listOf("auto", "square", "rounded", "eared", "shouldered", "kicked"),
                overscanGate, onOverscanGate)
            OverscanSegRow("齿孔 Holes", listOf("white", "black"), overscanHoles, onOverscanHoles)
            OverscanSegRow("载体 Carrier", listOf("none", "black", "open"), overscanCarrier, onOverscanCarrier)
            // 边码文字：胶片厂印在片基上的那行字（KODAK GB 200-7 / FUJI S-400 / EASTMAN 5219…）
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("边码文字 Edge Print", color = Color.White, fontSize = 13.sp)
                    Text("厂商印在片基上的型号与帧号", color = Ios.label2, fontSize = 11.sp)
                }
                Spacer(Modifier.weight(1f))
                Switch(checked = overscanEdgeText, onCheckedChange = onOverscanEdgeText)
            }
            // [r11 第 3 批] 光圈：印在边码里（真实胶片边上有镜头光圈记录）。
            // 用胶囊因为光圈是离散档位；最左「不印」= 0，与引擎语义一致。
            Text("光圈", color = Ios.label2, fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                F_STOPS.forEach { f ->
                    val active = kotlin.math.abs(edgeExtra.fNumber - f) < 0.05f
                    Text(if (f == 0f) "不印" else "f/${if (f % 1f == 0f) f.toInt().toString() else f.toString()}",
                        color = if (active) Orange else Color.White, fontSize = 12.sp,
                        modifier = Modifier.padding(end = 6.dp).clip(RoundedCornerShape(9.dp))
                            .background(if (active) Ios.panelRaised else Color.Transparent)
                            .border(if (active) 1.dp else 0.dp, if (active) Orange else Color.Transparent, RoundedCornerShape(9.dp))
                            .clickable { onEdgeExtra(edgeExtra.copy(fNumber = f)); onEdgeExtraCommit() }
                            .padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
            // 帧号：0 = 继续用随机种子（每次「换卷」自动变），指定后固定印这一格
            Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("起始帧号", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                Text(if (edgeExtra.frameNumber <= 0) "随机" else "${edgeExtra.frameNumber}",
                    color = Color.White, fontSize = 13.sp)
            }
            TickerSlider(
                value = edgeExtra.frameNumber.toFloat(),
                onValueChange = { onEdgeExtra(edgeExtra.copy(frameNumber = it.toInt())) },
                onValueChangeFinished = onEdgeExtraCommit,
                valueRange = 0f..40f, snapStep = 1f, majorStep = 5f, reduceMotion = reduceMotion,
                default = 0f,
                modifier = Modifier.padding(horizontal = 12.dp))
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("随机种子 Reseed", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                Text("换卷", color = Orange, fontSize = 13.sp, modifier = Modifier
                    .clip(RoundedCornerShape(9.dp)).background(Ios.panelRaised)
                    .clickable { onReseed() }.padding(horizontal = 14.dp, vertical = 7.dp))
            }
        }

        // ---- 日期后背（RFC-031）----
        // 独立于片边的开关：画面内角落(placement=frame)在裸照片上也能印，
        // 齿孔间(rebate)才需要片边。开源的三种字面这里都给。
        // 分段/开关改完立刻提交渲染；滑块拖动时只改值，松手才渲染（同其它滑块的规矩）。
        val applyDate: (DateBackCfg) -> Unit = { c -> onDateBack(c); onDateBackCommit() }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Ios.label4)
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("日期后背 Date Back", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Switch(checked = dateBack.active, onCheckedChange = { applyDate(dateBack.copy(active = it)) })
        }
        if (dateBack.active) {
            // 字面：LCD 七段 / 点阵 / 拍摄数据（RFC-033）
            OverscanSegRow("字面 Face", listOf("lcd", "dots", "data"), dateBack.style,
                { applyDate(dateBack.copy(style = it)) }) { it.uppercase() }
            // 位置：画面内四角 / 齿孔间（135）· 片边（120）
            OverscanSegRow("位置 Place", listOf("frame", "rebate"), dateBack.placement,
                { applyDate(dateBack.copy(placement = it)) }) { if (it == "frame") "画面内" else "齿孔间" }
            // 角落（仅画面内有效；齿孔间的位置由引擎按版面排）
            OverscanSegRow("角落 Corner", listOf("br", "bl", "tr", "tl"), dateBack.corner,
                { applyDate(dateBack.copy(corner = it)) }) {
                when (it) { "br" -> "右下"; "bl" -> "左下"; "tr" -> "右上"; else -> "左上" }
            }
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("字号 Size", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f)); Text("%.2f×".format(dateBack.size), color = Color.White, fontSize = 13.sp)
            }
            TickerSlider(value = dateBack.size, onValueChange = { onDateBack(dateBack.copy(size = it)) },
                onValueChangeFinished = onDateBackCommit, valueRange = 0.4f..3f, snapStep = 0.1f, majorStep = 1f,
                reduceMotion = reduceMotion, default = 1f, modifier = Modifier.padding(horizontal = 12.dp))
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("浓度 EV", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f)); Text("%+.1f".format(dateBack.ev), color = Color.White, fontSize = 13.sp)
            }
            TickerSlider(value = dateBack.ev, onValueChange = { onDateBack(dateBack.copy(ev = it)) },
                onValueChangeFinished = onDateBackCommit, valueRange = -2f..8f, snapStep = 0.5f, majorStep = 2f,
                reduceMotion = reduceMotion, default = 3.5f, modifier = Modifier.padding(horizontal = 12.dp))
            // [r11 第 3 批] 印字距画框边缘的距离（仅「画面内」位置有效；齿孔间由版面排）。
            // 引擎默认 3.0 / 2.4 mm，滑到 0 就贴边。
            if (dateBack.placement == "frame") {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("距边·横", color = Color.White, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    Text("%.1f mm".format(edgeExtra.insetX), color = Color.White, fontSize = 13.sp)
                }
                TickerSlider(
                    value = edgeExtra.insetX,
                    onValueChange = { onEdgeExtra(edgeExtra.copy(insetX = it)) },
                    onValueChangeFinished = onEdgeExtraCommit,
                    valueRange = 0f..15f, snapStep = 0.1f, majorStep = 1f, reduceMotion = reduceMotion,
                    default = 3f,
                    modifier = Modifier.padding(horizontal = 12.dp))
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("距边·纵", color = Color.White, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    Text("%.1f mm".format(edgeExtra.insetY), color = Color.White, fontSize = 13.sp)
                }
                TickerSlider(
                    value = edgeExtra.insetY,
                    onValueChange = { onEdgeExtra(edgeExtra.copy(insetY = it)) },
                    onValueChangeFinished = onEdgeExtraCommit,
                    valueRange = 0f..15f, snapStep = 0.1f, majorStep = 1f, reduceMotion = reduceMotion,
                    default = 2.4f,
                    modifier = Modifier.padding(horizontal = 12.dp))
            }
        }

        // ---- 暗房放大机（r11 第 1 批）----
        // 真实暗房：同一张底片，换相纸、拨放大机滤色片，颜色差很多 —— 这是胶片模拟
        // 最有质感的一段，比再多几种胶片更有用。
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Ios.label4)
        Text("暗房放大机", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
        Text("同一张底片换相纸、拨滤色片 —— 真实暗房里颜色就是这样变的",
            color = Ios.label2, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 12.dp))
        // 亮度：引擎的 print_exposure 是「少曝光更亮」，这里换算成摄影习惯的「档」，
        // 往右更亮。+1 档 = 印相曝光减半（2^-1）。
        val brightStops = (-Math.log(darkroom.exposure.toDouble()) / Math.log(2.0)).toFloat()
        Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("亮度", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("%+.1f 档".format(brightStops), color = Color.White, fontSize = 13.sp)
        }
        TickerSlider(
            value = brightStops.coerceIn(-2f, 2f),
            onValueChange = { onDarkroom(darkroom.copy(exposure = Math.pow(2.0, -it.toDouble()).toFloat())) },
            onValueChangeFinished = onDarkroomCommit,
            valueRange = -2f..2f, snapStep = 0.1f, majorStep = 1f, reduceMotion = reduceMotion,
            default = 0f,
            modifier = Modifier.padding(horizontal = 12.dp))
        // 黄 / 品红：二色性放大机头的两根轴。加黄 → 相更蓝，加品红 → 相更绿（引擎实测）。
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("黄滤片", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("%+.2f → 更蓝".format(darkroom.yShift), color = Color.White, fontSize = 13.sp)
        }
        TickerSlider(
            value = darkroom.yShift,
            onValueChange = { onDarkroom(darkroom.copy(yShift = it)) },
            onValueChangeFinished = onDarkroomCommit,
            valueRange = -1f..1f, snapStep = 0.05f, majorStep = 0.5f, reduceMotion = reduceMotion,
            default = 0f,
            modifier = Modifier.padding(horizontal = 12.dp))
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("品红滤片", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("%+.2f → 更绿".format(darkroom.mShift), color = Color.White, fontSize = 13.sp)
        }
        TickerSlider(
            value = darkroom.mShift,
            onValueChange = { onDarkroom(darkroom.copy(mShift = it)) },
            onValueChangeFinished = onDarkroomCommit,
            valueRange = -1f..1f, snapStep = 0.05f, majorStep = 0.5f, reduceMotion = reduceMotion,
            default = 0f,
            modifier = Modifier.padding(horizontal = 12.dp))
        // 预闪：印画面前先给相纸一次均匀曝光，抬暗部。有用区间只有 0…0.03，
        // 所以显示成 ×100（0…3），否则滑杆前 3% 就走完了全部有用范围。
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("预闪", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("%.2f".format(darkroom.preflash * 100f), color = Color.White, fontSize = 13.sp)
        }
        TickerSlider(
            value = (darkroom.preflash * 100f).coerceIn(0f, 3f),
            onValueChange = { onDarkroom(darkroom.copy(preflash = it / 100f)) },
            onValueChangeFinished = onDarkroomCommit,
            valueRange = 0f..3f, snapStep = 0.1f, majorStep = 1f, reduceMotion = reduceMotion,
            default = 0f,
            modifier = Modifier.padding(horizontal = 12.dp))

        // ---- 胶片细节强度（r11 第 1 批）----
        // 引擎里这三项默认都是开的、强度 1.0；以前宿主一个都没下发，只能用默认值。
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Ios.label4)
        Text("胶片细节", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("相纸光泽", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("%.2f×".format(darkroom.glare), color = Color.White, fontSize = 13.sp)
        }
        TickerSlider(
            value = darkroom.glare, onValueChange = { onDarkroom(darkroom.copy(glare = it)) },
            onValueChangeFinished = onDarkroomCommit,
            valueRange = 0f..3f, snapStep = 0.05f, majorStep = 1f, reduceMotion = reduceMotion,
            default = 1f,
            modifier = Modifier.padding(horizontal = 12.dp))
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("定向成色耦合", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("%.2f×".format(darkroom.dirCouplers), color = Color.White, fontSize = 13.sp)
        }
        TickerSlider(
            value = darkroom.dirCouplers, onValueChange = { onDarkroom(darkroom.copy(dirCouplers = it)) },
            onValueChangeFinished = onDarkroomCommit,
            valueRange = 0f..4f, snapStep = 0.1f, majorStep = 1f, reduceMotion = reduceMotion,
            default = 1f,
            modifier = Modifier.padding(horizontal = 12.dp))
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("光晕散射", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("%.2f×".format(darkroom.halationScatter), color = Color.White, fontSize = 13.sp)
        }
        TickerSlider(
            value = darkroom.halationScatter, onValueChange = { onDarkroom(darkroom.copy(halationScatter = it)) },
            onValueChangeFinished = onDarkroomCommit,
            valueRange = 0f..1f, snapStep = 0.05f, majorStep = 0.5f, reduceMotion = reduceMotion,
            default = 1f,
            modifier = Modifier.padding(horizontal = 12.dp))

        // ---- 相机（r11 第 1 批）----
        // 这三项都是「拍照时」的设定：滤色片改变进入镜头的光谱，测光决定自动曝光的
        // 算法，镜头虚化模拟老镜头的像差。改它们要重冲负片（比改暗房慢）。
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Ios.label4)
        Text("相机", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
        Text("镜头滤色片", color = Ios.label2, fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            CAMERA_FILTERS.forEach { (id, label) ->
                val active = camera.filter == id
                Text(label, color = if (active) Orange else Color.White, fontSize = 12.sp,
                    modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (active) Ios.panelRaised else Color.Transparent)
                        .border(if (active) 1.dp else 0.dp, if (active) Orange else Color.Transparent, RoundedCornerShape(10.dp))
                        .clickable { onCamera(camera.copy(filter = id)); onCameraCommit() }
                        .padding(horizontal = 12.dp, vertical = 7.dp))
            }
        }
        Text("测光方式", color = Ios.label2, fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            AE_METHODS.forEach { (id, label) ->
                val active = camera.aeMethod == id
                Text(label, color = if (active) Orange else Color.White, fontSize = 12.sp,
                    modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (active) Ios.panelRaised else Color.Transparent)
                        .border(if (active) 1.dp else 0.dp, if (active) Orange else Color.Transparent, RoundedCornerShape(10.dp))
                        .clickable { onCamera(camera.copy(aeMethod = id)); onCameraCommit() }
                        .padding(horizontal = 12.dp, vertical = 7.dp))
            }
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("镜头虚化", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("%.0f µm".format(camera.lensBlur), color = Color.White, fontSize = 13.sp)
        }
        TickerSlider(
            value = camera.lensBlur, onValueChange = { onCamera(camera.copy(lensBlur = it)) },
            onValueChangeFinished = onCameraCommit,
            valueRange = 0f..200f, snapStep = 5f, majorStep = 50f, reduceMotion = reduceMotion,
            default = 0f,
            modifier = Modifier.padding(horizontal = 12.dp))
    }
}

// 片边格式显示名 -> 引擎 kFormats 键
private fun osFormatKey(label: String): String = when (label) {
    "135 Half" -> "135_half"
    "135 宽幅" -> "135_xpan"
    "120 6×4.5" -> "120_645"
    "120 6×6" -> "120_6x6"
    "120 6×7" -> "120_6x7"
    "120 6×8" -> "120_6x8"
    "120 6×9" -> "120_6x9"
    "120 6×12" -> "120_6x12"
    "120 6×17" -> "120_6x17"
    else -> label.lowercase()
}

// 片边门幅的长/短比（与 overscan_port.cpp 的 kFormats 实测 gate 尺寸一致，非臆想）
private fun osGateRatio(format: String): Double = when (format) {
    "135_half" -> 24.0 / 18.0          // gate 24×18（portrait 半幅）
    "120_645" -> 56.0 / 41.5           // gate 56×41.5（Mamiya）
    "120_6x6" -> 1.0                   // 方幅 56×56
    "120_6x7" -> 69.5 / 56.0           // gate 69.5×56
    "120_6x8" -> 76.0 / 56.0
    "120_6x9" -> 84.0 / 56.0
    "135_xpan" -> 65.0 / 24.0
    "120_6x12" -> 112.0 / 56.0
    "120_6x17" -> 168.0 / 56.0
    else -> 36.25 / 24.3               // "135"：实测 36.25×24.3，3:2
}

// 开启片边时按当前照片比例自动选最接近的 gate 格式，让照片几乎不被裁切（片边仍引擎真实）
private fun osBestFormat(w: Int, h: Int): String {
    if (w <= 0 || h <= 0) return "135"
    val r = maxOf(w, h).toDouble() / minOf(w, h).toDouble()
    return listOf(
        "135" to 36.25 / 24.3, "135_half" to 24.0 / 18.0, "120_645" to 56.0 / 41.5,
        "120_6x6" to 1.0, "120_6x7" to 69.5 / 56.0, "120_6x8" to 76.0 / 56.0,
        "120_6x9" to 84.0 / 56.0, "135_xpan" to 65.0 / 24.0, "120_6x12" to 112.0 / 56.0,
        "120_6x17" to 168.0 / 56.0
    ).minBy { kotlin.math.abs(it.second - r) }.first
}

// ---------------------------------------------------------------------------
// 日期后背（RFC-031）的界面状态。
// 与片边一样属于"拍摄层"（SHOOT，非 live）：改一个值就要重冲一次负片。
// ---------------------------------------------------------------------------
data class DateBackCfg(
    val active: Boolean = false,
    val style: String = "lcd",        // lcd 七段液晶 | dots 点阵 | data 拍摄数据
    val placement: String = "frame",  // frame 画面内四角 | rebate 齿孔间(135)/片边(120)
    val corner: String = "br",        // br 右下 | bl 左下 | tr 右上 | tl 左上
    val size: Float = 1f,             // 0.4…3，相对基准字号
    val ev: Float = 3.5f,             // −2…8，印字的曝光量（浓淡）
)

/**
 * 暗房（放大机 + 胶片细节强度）。r11 第 1 批。
 *
 * 默认值全部与引擎默认一致（print_exposure=1、滤片=0、预闪=0、
 * glare/dir_couplers/scatter=1.0），所以「一进 App 不动它」的出片与 r10 完全相同。
 *
 * 前 4 项是 PRINT 层里**不需要重建管线**的字段（params.cpp:36-38 的判定函数），
 * 滑杆拖动只会重印相纸；后 3 项分别是 PRINT 的 glare 与 SHOOT 的 dir_couplers /
 * halation.scatter，改后 2 项仍要重冲（但滑杆松手才提交，可接受）。
 */
data class DarkroomCfg(
    val exposure: Float = 1f,        // print_exposure 0.05…20（引擎是反的：少曝光更亮）
    val yShift: Float = 0f,          // y_filter_shift −1…1（黄滤片 → 更蓝的相）
    val mShift: Float = 0f,          // m_filter_shift −1…1（品红滤片 → 更绿的相）
    val preflash: Float = 0f,        // preflash_exposure 0…1，有用区间 0…0.03，UI 用 ×100
    val glare: Float = 1f,           // glare_amount 1…30 的「倍数」语义：这里 0…3
    val dirCouplers: Float = 1f,     // dir_couplers_amount 0…4
    val halationScatter: Float = 1f, // halation_scatter_amount 0…1
)

/** 相机侧（r11 第 1 批）。滤片与测光都是 SHOOT 非 live：改一次要重冲负片。 */
data class CameraCfg(
    val filter: String = "",              // "" = 无；w8…w58 见 CAMERA_FILTERS
    // 必须是引擎默认值 "center_weighted"（params.hpp:325）：换成别的会让 solve()
    // 的测光结果变化，等于一进 App 就改掉了现有出片的曝光。
    val aeMethod: String = "center_weighted",
    val lensBlur: Float = 0f,             // lens_blur_um 0…200
)

// Kodak Wratten 相机滤色片（engine/src/core/camera_filters.hpp 的实际光谱表）
val CAMERA_FILTERS: List<Pair<String, String>> = listOf(
    "" to "无",
    "w8" to "黄 No.8",
    "w11" to "黄绿 No.11",
    "w12" to "深黄 No.12",
    "w15" to "深橙 No.15",
    "w21" to "橙 No.21",
    "w25" to "红 No.25",
    "w47" to "蓝 No.47",
    "w58" to "绿 No.58",
)

// 测光方式（params.cpp:361-366 的合法值）。第一个是引擎默认，保持现状用。
val AE_METHODS: List<Pair<String, String>> = listOf(
    "center_weighted" to "平均·加权（默认）",
    "balanced" to "均衡",
    "center" to "中央重点",
    "average" to "平均",
    "median" to "中值",
    "protect_highlights" to "保高光",
    "protect_shadows" to "保暗部",
)

/**
 * 片边 / 日期的补充参数（r11 第 3 批）。默认值全部与引擎默认一致，
 * 所以「一进 App 不动它」的片边输出与 r8 修好的版本完全相同。
 */
data class EdgeExtraCfg(
    val fNumber: Float = 0f,       // overscan_f_number：0 = 不印（引擎语义 >0 才印）
    val frameNumber: Int = 0,      // overscan_frame_number：0 = 由随机种子决定帧号
    val insetX: Float = 3f,        // date_imprint_inset_x，mm（引擎默认 3.0）
    val insetY: Float = 2.4f,      // date_imprint_inset_y，mm（引擎默认 2.4）
)

// 常见光圈档位（0 = 不印）。用胶囊而不是滑杆：光圈是离散档位，
// 拖滑杆永远停不到 f/5.6。
val F_STOPS: List<Float> = listOf(0f, 1.4f, 2f, 2.8f, 4f, 5.6f, 8f, 11f, 16f, 22f)

// 片幅 -> 胶片规格。同一卷胶片在 135 与 120 上印的字并不一样，边码表按规格分两列。
private fun edgeGauge(format: String): String =
    if (format == "135" || format == "135_half" || format == "135_xpan") "135" else "120"

// 片边的印刷名，逐条照搬开源 Session+FilmEdge.swift::edgeText(for:gauge:) 的实测表
// （owner 的 reference_film/ 片条，2026-10-03）：值为 (135 印的字, 120 印的字)。
// 这些是胶片厂商自己印在片基上的字，不是产品目录名 —— Gold 200 印 "GB 200-7"，
// Ektachrome 印 "E100"，Provia 印 "FUJI RDPIII"，Vision3 印 Eastman 编号。
private val EDGE_PRINT: Map<String, Pair<String, String>> = mapOf(
    // 表内字符串与原版引擎 `Session+FilmEdge.swift::edgeText(for:gauge:)` 逐字一致：
    // 胶片自己印在边上的字（不是 App 里显示的名字）。表外的胶片沿用原版的规则——
    // 整条型号名大写（含厂商），两边同一种印法。
    "kodak_portra_400" to ("KODAK PORTRA 400" to "KODAK PORTRA 400"),
    "kodak_portra_160" to ("KODAK PORTRA 160" to "KODAK PORTRA 160"),
    "kodak_ektar_100" to ("KODAK EKTAR 100" to "KODAK EKTAR 100"),
    "kodak_gold_200" to ("KODAK GB 200-7" to "KODAK 200"),
    "kodak_portra_800" to ("KODAK PORTRA 800-3" to "KODAK PORTRA 800"),
    "kodak_portra_800_push1" to ("KODAK PORTRA 800-3" to "KODAK PORTRA 800"),
    "kodak_portra_800_push2" to ("KODAK PORTRA 800-3" to "KODAK PORTRA 800"),
    "kodak_ultramax_400" to ("KODAK GC 400" to "KODAK GC 400"),
    "kodak_ektachrome_100" to ("KODAK E100" to "KODAK E100"),
    "fujifilm_c200" to ("FUJI 200" to "FUJI 200"),
    "fujifilm_xtra_400" to ("S-400" to "FUJI S-400"),
    "fujifilm_pro_400h" to ("PRO400H" to "FUJI PRO400H"),
    "fujifilm_provia_100f" to ("FUJI RDPIII" to "FUJI RDPIII"),
    "fujifilm_velvia_100" to ("RVP100" to "FUJI RVP100"),
    "kodak_vision3_50d" to ("EASTMAN 5203" to "EASTMAN 5203"),
    "kodak_vision3_250d" to ("EASTMAN 5207" to "EASTMAN 5207"),
    "kodak_vision3_200t" to ("EASTMAN 5213" to "EASTMAN 5213"),
    "kodak_vision3_500t" to ("EASTMAN 5219" to "EASTMAN 5219"),
    "cinestill_800t" to ("CINESTILL 800T" to "CINESTILL 800T"),
    "kodak_tri_x_400" to ("KODAK 400TX" to "KODAK 400TX"),
    "kodak_tmax_100" to ("KODAK 100TMX" to "KODAK 100TMX"),
    "fujifilm_neopan_acros_100_ii" to ("FUJI 100 ACROS II" to "FUJI 100 ACROS II"),
    "ilford_hp5_plus_400" to ("ILFORD HP5 PLUS" to "ILFORD HP5 PLUS"),
    "cinestill_50d" to ("CINESTILL 50D" to "CINESTILL 50D"),
    "kodak_verita_200d" to ("KODAK VERITA 200D" to "KODAK VERITA 200D"),
    "kodak_kodachrome_64" to ("KODAK KODACHROME 64" to "KODAK KODACHROME 64"),
)

// 表外的胶片退回型号名本身（大写）。与开源的 `stock.name.uppercased()` 同义：
// 引擎会按该胶片的版式再截断到能放下的长度，所以这里不必手工缩短。
private fun edgeTextFor(filmId: String, gauge: String): String {
    EDGE_PRINT[filmId]?.let { return if (gauge == "120") it.second else it.first }
    val label = ALL_VARIANTS.firstOrNull { it.id == filmId }?.label ?: filmId
    return label.substringBefore(" · ").trim().uppercase()
}

// JSON 字符串转义（片边名与日期都在 JSON 里，引号/反斜杠必须转义）
// [r11·第0批] PRINT 层的参数字段（对应 params.cpp 里 LAYER == PRINT 的那些）。
// 只改这些时负片完全不变，可以用 spk_reprint 跳过重冲。
private val PRINT_LAYER_KEYS = setOf(
    "print_stock", "print_exposure", "m_filter_shift", "y_filter_shift",
    "c_filter_neutral", "m_filter_neutral", "y_filter_neutral",
    "preflash_exposure", "enlarger_illuminant", "glare_active", "glare_amount",
    "scanner_white_correction", "scanner_black_correction", "scanner_lens_blur",
    "output_color_space", "output_cctf_encoding", "extended_dynamic_range",
    "filter_shift_scale", "preview_long_edge",
)
// 注意：`scan_film` **故意不在这张表里**。它虽然也是 PRINT 层字段，但引擎在
// overscan 的布局计算里按它选「被扫描的是胶片还是相纸」（overscan.cpp:767
// `params_.io.scan_film ? params_.film : params_.print`）—— 那是负片阶段产出的
// 片边缓存。若走 reprint（复用缓存负片）就沿用了旧布局，片基颜色会错。
// 所以切换直扫底片一律走完整渲染：一个罕见开关，不值得为它冒缓存不一致的险。

/**
 * 两个 delta 之间是否「只有 PRINT 层变化」。
 *
 * PRINT 层是配光之后印相纸那一段：换相纸、拨放大机滤片、改光泽强度，负片一个
 * 像素都不变，所以能 reprint 而不是重冲。这是"切相纸慢"的根因解。
 *
 * 返回 true 的条件：所有非 PRINT 字段完全相同，且至少有一个 PRINT 字段不同
 * （完全相同就没必要渲染，返回 false 让上层走正常路径）。
 */
private fun onlyPrintLayerChanged(prevJson: String, curJson: String): Boolean {
    val a = runCatching { org.json.JSONObject(prevJson) }.getOrNull() ?: return false
    val b = runCatching { org.json.JSONObject(curJson) }.getOrNull() ?: return false
    val keys = a.keys().asSequence().toSet() + b.keys().asSequence().toSet()
    var printDiff = false
    for (k in keys) {
        val same = (a.opt(k)?.toString() ?: "") == (b.opt(k)?.toString() ?: "")
        if (k in PRINT_LAYER_KEYS) {
            if (!same) printDiff = true
        } else if (!same) {
            return false          // 非 PRINT 字段变了 → 必须重冲
        }
    }
    return printDiff
}

// [r11·第2批] 裁剪比例：值是「目标宽 / 高」，0 = 不裁（原始构图）。
val CROP_RATIOS: List<Pair<String, Double>> = listOf(
    "原始" to 0.0,
    "1:1" to 1.0,
    "4:5" to 4.0 / 5.0,
    "3:4" to 3.0 / 4.0,
    "2:3" to 2.0 / 3.0,
    "16:9" to 16.0 / 9.0,
    "9:16" to 9.0 / 16.0,
    "65:24" to 65.0 / 24.0,
)

/**
 * 算出居中裁剪窗（左上角 + 宽高，都是 0…1 归一化），并针对拉直做 refit。
 *
 * 引擎的 `geometry_crop_x/y` 是裁剪窗**左上角**（pipeline.cpp 用 crop_x + crop_w/2
 * 求中心），不是中心点 —— 这点写错就是 r1 那次「片门画面破损」。
 *
 * refit 的必要性：引擎先裁再按中心旋转，输出尺寸 = 裁剪尺寸。若旋转后源坐标
 * 落到裁剪窗之外，会取到窗外内容或被钳位，四角就出现拉伸。收缩到「旋转后仍能
 * 覆盖输出框」的最大内接矩形，就没有这个现象 —— 与上游 Geometry 的 fit 行为一致
 * （拖到 45° 时画面自动缩小到还放得下的部分）。
 */
private fun computeCrop(w: Double, h: Double, ratioIdx: Int, rotDeg: Double): DoubleArray {
    var cw = 1.0
    var ch = 1.0
    val ratio = CROP_RATIOS.getOrNull(ratioIdx)?.second ?: 0.0
    if (ratio > 0.0 && w > 0.0 && h > 0.0) {
        val srcR = w / h
        if (srcR > ratio) cw = (ratio * h) / w      // 源更宽 → 左右裁
        else ch = w / (ratio * h)                   // 源更高 → 上下裁
        cw = cw.coerceIn(0.05, 1.0)
        ch = ch.coerceIn(0.05, 1.0)
    }
    // 拉直 refit
    if (rotDeg != 0.0 && cw > 0.0 && ch > 0.0) {
        val th = Math.abs(rotDeg) * Math.PI / 180.0
        val cs = Math.cos(th); val sn = Math.sin(th)
        val cwPx = cw * w; val chPx = ch * h
        if (cwPx > 1e-6 && chPx > 1e-6) {
            // 旋转矩形覆盖轴对齐框 (W*s, H*s) 的条件：
            //   W*s*cos + H*s*sin <= W  且  W*s*sin + H*s*cos <= H
            val k1 = cs + sn * (chPx / cwPx)
            val k2 = sn * (cwPx / chPx) + cs
            val s = 1.0 / maxOf(k1, k2)
            if (s > 0.0 && s < 1.0) { cw *= s; ch *= s }
        }
    }
    val cx = (1.0 - cw) / 2.0
    val cy = (1.0 - ch) / 2.0
    return doubleArrayOf(cx, cy, cw, ch)
}

private fun jsonEsc(s: String): String =
    s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ")

// 一位小数、去掉末尾的 .0：1.8 / 2 / 11（与开源 trimmed() 一致）
private fun trimNum(v: Double): String {
    val s = "%.1f".format(v)
    return if (s.endsWith(".0")) s.dropLast(2) else s
}

// 读照片的拍摄日与拍摄数据（RFC-031/033）。RAW 与栅格都由 ExifInterface 覆盖；
// 读不到就返回 null/空，界面会退回当天日期、并且不印数据行。
private fun readExifShooting(ctx: Context, uri: Uri): Pair<IntArray?, String> {    var day: IntArray? = null
    var line = ""
    runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            val ex = ExifInterface(ins)
            val dt = ex.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: ex.getAttribute(ExifInterface.TAG_DATETIME)
            dt?.let { s ->
                Regex("""(\d{4})[:\-](\d{1,2})[:\-](\d{1,2})""").find(s)?.let { m ->
                    day = intArrayOf(
                        m.groupValues[1].toIntOrNull() ?: 0,
                        m.groupValues[2].toIntOrNull() ?: 0,
                        m.groupValues[3].toIntOrNull() ?: 0
                    )
                }
            }
            // 数据行：快门、光圈、模式、补偿、等效焦距；上限 22 字符（RFC-033 §5），
            // 放不下就从右往左丢字段 —— 与开源 ShootingData.dataText 同一规则。
            val f = mutableListOf<String>()
            ex.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.toDoubleOrNull()?.let { t ->
                if (t > 0) f += if (t >= 1.0) "${trimNum(t)}s" else "1/${(1.0 / t).toInt()}"
            }
            ex.getAttribute(ExifInterface.TAG_F_NUMBER)?.toDoubleOrNull()?.let { f += "F${trimNum(it)}" }
            ex.getAttribute(ExifInterface.TAG_EXPOSURE_PROGRAM)?.toIntOrNull()?.let { p ->
                when (p) { 1 -> f += "M"; 2 -> f += "P"; 3 -> f += "A"; 4 -> f += "S" }
            }
            ex.getAttribute(ExifInterface.TAG_EXPOSURE_BIAS_VALUE)?.toDoubleOrNull()?.let { b ->
                val r = kotlin.math.round(b * 10) / 10.0
                if (r != 0.0) f += "%+.1f".format(r)
            }
            ex.getAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM)?.toIntOrNull()?.let { f += "${it}mm" }
            while (f.isNotEmpty() && f.joinToString(" ").length > 22) f.removeAt(f.lastIndex)
            line = f.joinToString(" ")
        }
    }
    return day to line
}

/**
 * [r11 第 3 批] 读 EXIF 光圈。读不到返回 0（= 片边不印光圈），不编造。
 * 只在导入时调一次，重复开一次流换取"不改动已有 readExifShooting 的签名"。
 */
private fun readExifAperture(ctx: Context, uri: Uri): Float = runCatching {
    ctx.contentResolver.openInputStream(uri)?.use { ins ->
        val ex = ExifInterface(ins)
        val f = ex.getAttribute(ExifInterface.TAG_F_NUMBER)?.toDoubleOrNull()
        if (f != null && f > 0.0) f.toFloat() else 0f
    } ?: 0f
}.getOrDefault(0f)

// 一个带左标签的分段胶囊行（片边枚举选择）
@Composable
fun OverscanSegRow(title: String, options: List<String>, current: String, onSelect: (String) -> Unit,
                   display: (String) -> String = { o: String -> if (o == "auto") "Auto" else o.replaceFirstChar { it.uppercase() } }) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Color.White, fontSize = 13.sp)
        Spacer(Modifier.weight(1f))
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            options.forEach { o ->
                val active = current == o
                Text(display(o),
                    color = if (active) Orange else Color.White, fontSize = 12.sp,
                    modifier = Modifier.padding(start = 6.dp).clip(RoundedCornerShape(9.dp))
                        .background(if (active) Ios.panelRaised else Color.Transparent)
                        .border(if (active) 1.dp else 0.dp, if (active) Orange else Color.Transparent, RoundedCornerShape(9.dp))
                        .iosTap(pressScale = 0.95f, pressDim = 0.85f, haptic = true) { onSelect(o) }
                        .padding(horizontal = 10.dp, vertical = 6.dp))
            }
        }
    }
}

// 拿 Uri 的真实文件名（photopicker 尾段只有数字），用于 RAW 扩展名检测
private fun rawDisplayName(ctx: Context, uri: Uri): String {
    var name = uri.lastPathSegment?.lowercase() ?: ""
    runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) c.getString(i)?.let { if (it.isNotBlank()) name = it.lowercase() }
            }
        }
    }
    return name
}

// [r11 第 4 批] 源文件名（不含扩展名，保留原始大小写）——导出命名 token「原片名」用。
// 与 rawDisplayName 的区别：那个为了判扩展名统一转了小写，直接拿来当文件名不好看。
private fun displayStemName(ctx: Context, uri: Uri): String {
    var name = uri.lastPathSegment ?: "IMG"
    runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) c.getString(i)?.let { if (it.isNotBlank()) name = it }
            }
        }
    }
    return name.substringBeforeLast('.').ifEmpty { "IMG" }
}

// RAW 解码：content Uri 拷贝到缓存文件，走引擎 LibRaw 解码（decodeRawPhoto）→ packed RGB float(线性 ProPhoto)
private fun decodeRawPhoto(ctx: Context, uri: Uri, eng: SpektraEngine): Triple<FloatArray, Int, Int>? {
    val f = File(ctx.cacheDir, "import_raw_${System.currentTimeMillis()}.dng")
    try {
        ctx.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } } ?: return null
        val r = eng.decodeRaw(f.absolutePath) ?: return null
        return Triple(r.first, r.second.first, r.second.second)
    } finally {
        runCatching { f.delete() }
    }
}

private fun decodePhotoToFloat(ctx: Context, uri: Uri): Triple<FloatArray, Int, Int>? {
    val resolver = ctx.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val maxEdge = 3000
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    var bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
    bmp = applyExifRotation(bmp, uri, ctx)
    val scale = minOf(1f, maxEdge.toFloat() / maxOf(bmp.width, bmp.height))
    if (scale < 1f) {
        val nw = (bmp.width * scale).toInt().coerceAtLeast(1); val nh = (bmp.height * scale).toInt().coerceAtLeast(1)
        bmp = Bitmap.createScaledBitmap(bmp, nw, nh, true)
    }
    val fw = bmp.width; val fh = bmp.height; val n = fw * fh
    val px = IntArray(n); bmp.getPixels(px, 0, fw, 0, 0, fw, fh)
    val f = FloatArray(n * 3); var i = 0
    for (p in px) { f[i++] = ((p shr 16) and 0xFF) / 255f; f[i++] = ((p shr 8) and 0xFF) / 255f; f[i++] = (p and 0xFF) / 255f }
    if (!bmp.isRecycled) bmp.recycle()
    return Triple(f, fw, fh)
}

/** 采样平均色（16×16 网格）：只用于日志里判"缩略图是不是真的被印上了、有没有跟着胶片变"。 */
private fun avgHex(b: Bitmap): String {
    val stepX = (b.width / 16).coerceAtLeast(1); val stepY = (b.height / 16).coerceAtLeast(1)
    var r = 0L; var g = 0L; var bl = 0L; var n = 0
    var y = 0
    while (y < b.height) {
        var x = 0
        while (x < b.width) {
            val c = b.getPixel(x, y)
            r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; bl += c and 0xFF; n++
            x += stepX
        }
        y += stepY
    }
    if (n == 0) return "?"
    return "%02x%02x%02x".format(r / n, g / n, bl / n)
}

private fun makeThumb(f: FloatArray, w: Int, h: Int, edge: Int): Bitmap {
    val scale = edge.toFloat() / maxOf(w, h)
    val nw = (w * scale).toInt().coerceAtLeast(1); val nh = (h * scale).toInt().coerceAtLeast(1)
    val bmp = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
    val px = IntArray(nw * nh); var k = 0
    for (y in 0 until nh) for (x in 0 until nw) {
        val sx = (x / scale).toInt().coerceIn(0, w - 1); val sy = (y / scale).toInt().coerceIn(0, h - 1)
        val o = (sy * w + sx) * 3
        val r = (f[o] * 255).toInt().coerceIn(0, 255); val g = (f[o + 1] * 255).toInt().coerceIn(0, 255); val b = (f[o + 2] * 255).toInt().coerceIn(0, 255)
        px[k++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    bmp.setPixels(px, 0, nw, 0, 0, nw, nh)
    return bmp
}

// 对全尺寸 float 源做 box 平均降采样到长边≤maxEdge，供缩略图渲染使用（避免每次拿全尺寸 float open）
private fun downsampleFloat(f: FloatArray, w: Int, h: Int, maxEdge: Int): Triple<FloatArray, Int, Int> {
    val longEdge = maxOf(w, h)
    if (longEdge <= maxEdge) return Triple(f, w, h)
    val scale = maxEdge.toFloat() / longEdge
    val nw = maxOf(1, (w * scale).toInt()); val nh = maxOf(1, (h * scale).toInt())
    val out = FloatArray(nw * nh * 3)
    for (y in 0 until nh) {
        val y0 = (y.toLong() * h / nh).toInt(); val y1 = ((y + 1).toLong() * h / nh).toInt().coerceAtMost(h)
        for (x in 0 until nw) {
            val x0 = (x.toLong() * w / nw).toInt(); val x1 = ((x + 1).toLong() * w / nw).toInt().coerceAtMost(w)
            var r = 0.0; var g = 0.0; var b = 0.0; var cnt = 0
            for (sy in y0 until y1) {
                var i = (sy * w + x0) * 3
                for (sx in x0 until x1) { r += f[i]; g += f[i + 1]; b += f[i + 2]; i += 3; cnt++ }
            }
            if (cnt > 0) { r /= cnt; g /= cnt; b /= cnt }
            val o = (y * nw + x) * 3
            out[o] = r.toFloat(); out[o + 1] = g.toFloat(); out[o + 2] = b.toFloat()
        }
    }
    return Triple(out, nw, nh)
}

private fun applyExifRotation(bmp: Bitmap, uri: Uri, ctx: Context): Bitmap {
    return try {
        val orientation = ctx.contentResolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) } ?: ExifInterface.ORIENTATION_NORMAL
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            else -> return bmp
        }
        Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    } catch (_: Exception) { bmp }
}

private fun generateTestFrame(w: Int, h: Int): FloatArray {
    val px = FloatArray(w * h * 3); var i = 0
    for (y in 0 until h) for (x in 0 until w) {
        val r = x.toFloat() / w; val g = y.toFloat() / h
        val b = 0.5f + 0.5f * kotlin.math.sin((x + y) / 40f)
        val dx = (x - w / 2f) / (w / 2f); val dy = (y - h / 2f) / (h / 2f)
        val glow = 0.35f * kotlin.math.exp(-(dx * dx + dy * dy) * 3f)
        px[i++] = (r * 0.9f + glow).coerceIn(0f, 1f); px[i++] = (g * 0.8f + glow * 0.8f).coerceIn(0f, 1f); px[i++] = (b * 0.9f + glow * 0.9f).coerceIn(0f, 1f)
    }
    return px
}
