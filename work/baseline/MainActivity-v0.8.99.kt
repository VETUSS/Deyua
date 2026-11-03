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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.geometry.Offset
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// 全局渲染互斥锁：主预览渲染、缩略图、导出共享同一 Vulkan GPU / 同一个 command pool，
// 必须串行执行，否则并发 setParams/renderToBitmap 不只是降速，还会直接写坏队列。
//
// [v0.8.97] 从 `Any()` 改成**可替换的 ReentrantLock**。原因：引擎在 Vulkan 层卡死时
// （某次队列提交永不回头），`spk_render` 会一直持有 `session->lock`，于是后面所有渲染、
// 包括导出，全都排在它后面等到天荒地老 —— 这就是"必须退出软件重进"的机制。
// 换一把新锁 + 新建一个引擎实例，可以让**新请求不再排在那具尸体后面**，
// 从而实现"卡死自愈"，不用杀进程。
@Volatile private var renderGate = java.util.concurrent.locks.ReentrantLock()
// 主渲染优先标志：主渲染进行/等待时缩略图让位，避免缩略图占锁饿死主渲染
@Volatile private var mainRenderPending = false
// 引擎代次：卡死自愈时 +1，用来让「上一代」迟到的结果不覆盖新一代的画面
@Volatile private var renderEpoch = 0

/**
 * 抢渲染锁：拿到就执行 block，拿不到（超时 = 上一轮卡死）就返回 null 立刻走人。
 * 关键点是 **不无限等**：老代码用 `synchronized` 死等，一次卡死就把后面所有线程永久挂住。
 */
private inline fun <T> withRenderGate(waitMs: Long, block: () -> T): T? {
    val gate = renderGate
    val got = try { gate.tryLock(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
              catch (e: InterruptedException) { false }
    if (!got) return null
    try { return block() } finally { gate.unlock() }
}

// Apple 流体规范：可中断弹簧动画；系统开启"减少动态"时自动降级为瞬时（snap）
fun <T> fluidSpec(reduce: Boolean): AnimationSpec<T> =
    if (reduce) snap()
    else spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)

// iOS 分段控制（图二参考）：选中段=白底黑字圆角胶囊，未选中=深色圆角灰字；容器深色圆角承载
@Composable
fun SegmentedControl(selected: Int, options: List<Pair<String, Int>>, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    // iOS 分段控制标准比例：整高约 32dp，文字 13sp 常规、选中 semibold，胶囊白底/未选中深色灰字
    Row(modifier.clip(RoundedCornerShape(9.dp)).background(Ios.panelRaised).padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
        options.forEach { (label, value) ->
            val sel = value == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                    .background(if (sel) Color.White else Color.Transparent)
                    .clickable { onSelect(value) }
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
        Variant("kodak_portra_endura", "Porta Endura"),
        Variant("kodak_supra_endura", "Supera Endura"),
        Variant("kodak_ultra_endura", "Ultra Endura"),
        Variant("kodak_endura_premier", "Endura Premier"),
        Variant("kodak_ektacolor_edge", "Ektacolor Edge"),
    )),
    StockGroup("Fujifilm 相纸", listOf(
        Variant("fujifilm_crystal_archive_typeii", "Crystal Archiva II"),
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

// ---------------------------------------------------------------------------
// [v0.8.96] 黑白胶片必须配黑白银盐相纸。
//
// 引擎**不会**替宿主配对：黑白负片印在彩色相纸上会整张发橙 —— 没有对应的
// 滤色片组，物理上就印不出来。开源端 `StockCatalog.canPrint()` 的注释写得很直白：
// "A black-and-white negative on a colour paper prints orange (no filter pack
// exists for the pair)"。实测缩略图平均色也确实是从 818082 变成 c97759。
// 所以配色这件事只能在宿主做。
// ---------------------------------------------------------------------------
private val MONO_FILM_IDS = setOf(
    "fujifilm_neopan_acros_100_ii", "ilford_hp5_plus_400", "kodak_tmax_100", "kodak_tri_x_400",
)
private const val SILVER_PAPER = "ilford_multigrade_iv_rc"
private const val COLOUR_PAPER = "kodak_portra_endura"

fun isMonoStock(id: String): Boolean = id in MONO_FILM_IDS || id == SILVER_PAPER

/** 反转片（幻灯片）：已经是一张正像，不该再"印"到相纸上，而是直接扫。 */
private val POSITIVE_FILM_IDS = setOf(
    "kodak_ektachrome_100", "kodak_kodachrome_64", "fujifilm_velvia_100", "fujifilm_provia_100f",
)
fun isPositiveFilm(id: String): Boolean = id in POSITIVE_FILM_IDS

/** 这张相纸能不能印这个胶片：黑白对黑白、彩色对彩色。 */
fun canPrint(film: String, paper: String): Boolean = isMonoStock(film) == isMonoStock(paper)

/** 真正下发给引擎的相纸：配对不成立就换成该胶片该用的那种纸，别让它印成一片橙。 */
fun paperFor(film: String, paper: String): String =
    if (canPrint(film, paper)) paper else if (isMonoStock(film)) SILVER_PAPER else COLOUR_PAPER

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
    var overscanCameraSeed by remember { mutableIntStateOf(1) }
    var overscanFrameSeed by remember { mutableIntStateOf(1) }
    // [v0.8.94] 片边上的边码文字（RFC-032 的 edge_text）与帧号。
    // 引擎不猜文字：`edge_text` 为空就什么都不印，所以这里按所选胶片自动填
    // （口径与开源端 Session.edgeText(for:gauge:) 完全一致），用户也可以自己改。
    var edgeTextCustom by remember { mutableStateOf("") }   // "" = 跟随胶片自动
    var frameNumber by remember { mutableIntStateOf(0) }    // 0 = 由帧种子随机
    // [v0.8.94] 日期后背（RFC-031）：片边上的日期/拍摄数据印字
    var dateActive by remember { mutableStateOf(false) }
    var dateStyle by remember { mutableStateOf("lcd") }      // lcd | dots | data
    var dateText by remember { mutableStateOf(defaultDateText()) }
    var dateTextAuto by remember { mutableStateOf(true) }   // 用户手改过就不再被新照片的 EXIF 覆盖
    var datePlacement by remember { mutableStateOf("frame") } // frame（画面内）| rebate（片边）
    var dateCorner by remember { mutableStateOf("br") }
    var dateSize by remember { mutableFloatStateOf(1f) }
    var dateEv by remember { mutableFloatStateOf(3.5f) }
    var renderTick by remember { mutableIntStateOf(0) }
    var section by remember { mutableIntStateOf(0) }   // 0=胶片 1=相纸
    // [v0.8.94] 品牌系列筛选提到屏幕级：原来放在 FilmPaperTab 里，
    // 切到「格式」再切回来时整个 Tab 离开组合，remember 状态被丢弃 → 系列重置回「全部」，
    // 于是格子里冒出没有缩略图的型号（退化成原始照片，看着就是"颜色不对"）。
    var series by remember { mutableStateOf("全部") }
    var thumbReq by remember { mutableIntStateOf(0) }  // 缩略图渲染请求版本号，用于取消过期的缩略图渲染

    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var photoBmp by remember { mutableStateOf<Bitmap?>(null) }
    var photoData by remember { mutableStateOf<Triple<FloatArray, Int, Int>?>(null) }
    var thumbSrc by remember { mutableStateOf<Triple<FloatArray, Int, Int>?>(null) } // 缩略图专用小尺寸源（长边~600），避免每次拿全尺寸 float 渲染
    var thumbCache by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    var session by remember { mutableLongStateOf(0L) }
    // [v0.8.98] 当前 session 里"已经烘进去"的门幅裁切键（"" = 未裁 = 全幅）。
    // 换片幅 / 开关片边时它会变，必须用裁好的像素重开 session（见 gateCropRect）。
    var sessionCrop by remember { mutableStateOf("") }
    // [v0.8.99] 当前 session 的源图是否被宿主转过 90°（见 gateRotateHelps）：
    // 出图后要逆时针转回来，日期角也要左右互换。
    var sessionRotated by remember { mutableStateOf(false) }
    var sourceW by remember { mutableIntStateOf(0) }
    var sourceH by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var showLog by remember { mutableStateOf(false) }
    var showGallery by remember { mutableStateOf(false) }
    var savedRecipe by remember { mutableStateOf("") }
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

    // 用户在「片边」里改过边码就用用户的；没改过就按当前胶片 + 片幅自动取
    fun effectiveEdgeText(): String =
        if (edgeTextCustom.isNotBlank()) edgeTextCustom.trim()
        else edgeTextFor(filmVariant, overscanFormat)

    // [v0.8.99] 源图被顺时针转过 90° 时，引擎眼里的"右下角"在最终画面上是左下角。
    // 顺时针 90° 把原图的角这样搬过去：TL→TR，TR→BR，BR→BL，BL→TL。
    // 用户选的是最终画面上的角，所以这里要反着换算出该让引擎印在哪个角。
    fun dateCornerOnFrame(): String {
        if (!sessionRotated) return dateCorner
        return when (dateCorner) {
            "tl" -> "tr"; "tr" -> "br"; "br" -> "bl"; "bl" -> "tl"; else -> dateCorner
        }
    }

    fun buildDelta(): String = buildString {
        append("{\"film_stock\":\"${filmVariant}\",\"print_stock\":\"${paperFor(filmVariant, printVariant)}\",")
        // [v0.8.96] 反转片直接走"扫描"而不是"印相"：幻灯片本身就是正像，再印到负纸上
        // 会得到一片发褐的糊图（实测缩略图平均色 a36047）。开源端 reference host 的
        // validate_settings() 就是 `return film->is_positive`，并且**换片时必须重发**：
        // "otherwise the previous slide's direct-scan mode would survive the stock change"。
        // 所以这里每帧都发，回到负片时发 false。
        append("\"scan_film\":${isPositiveFilm(filmVariant)},")
        append("\"exposure_compensation_ev\":${exposureEv},")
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
        append("\"grain_active\":$grainOn,\"grain_amount\":$grainAmount,\"grain_sublayers_active\":$grainOn,")
        // 片边（引擎真实 overscan）
        // [v0.8.94] `overscan_active` 必须**每帧显式下发**。引擎的 apply_delta 只改传进来的
        // 字段（其余字段是粘性的），老代码只在开启时发 true、关闭时一字不发，于是引擎一直
        // 保持上一次的 true —— 用户看到的就是"关掉开关还在出片边，必须杀进程重进才好"。
        append("\"overscan_active\":$overscanActive,")
        // 边码文字：引擎不猜文字，空串就什么都不印。这里按当前胶片 + 片幅自动取，
        // 用户改过就用用户的值（口径同开源端 Session.edgeText(for:gauge:)）。
        append("\"overscan_edge_text\":${jsonStr(effectiveEdgeText())},")
        append("\"overscan_frame_number\":$frameNumber,")
        if (overscanActive) {
            append("\"overscan_format\":\"$overscanFormat\",\"overscan_mode\":\"$overscanMode\",")
            append("\"overscan_camera_seed\":$overscanCameraSeed,\"overscan_frame_seed\":$overscanFrameSeed,")
            append("\"overscan_fog\":$overscanFog,\"overscan_leaks\":$overscanLeaks,")
            append("\"overscan_gate\":\"$overscanGate\",\"overscan_holes\":\"$overscanHoles\",\"overscan_carrier\":\"$overscanCarrier\"")
            // [v0.8.98] 门幅裁切已改在宿主做（见 gateCropRect 的注释）：
            // 交给引擎的图**本身**就是门幅比例，所以这里永远发恒等裁切，
            // 让引擎的 geometry 节点（double-float 核）彻底不跑 —— 它一跑就会
            // 在 Adreno 上把 GPU 卡死，这正是"换片幅没反应、随后整机卡住"的根因。
            append(",\"geometry_crop_x\":0,\"geometry_crop_y\":0,\"geometry_crop_w\":1,\"geometry_crop_h\":1")
        } else {
            // 非片边：显式复位裁切，避免上次片边留下的 gate crop 残留（geometry_crop 是粘性的）
            append("\"geometry_crop_x\":0,\"geometry_crop_y\":0,\"geometry_crop_w\":1,\"geometry_crop_h\":1")
        }
        // [v0.8.94] 日期后背（RFC-031）。同样是粘性参数：不显式发 false，关掉开关后
        // 引擎还会继续印上一个日期。`rebate`（印在片缝上）没有片边就无处可印，
        // 此时退回画面内，不让用户对着一片空白找不到原因。
        //
        // [v0.8.95-fix2] 用列表拼再 join：老写法在日期关闭时会留下一个尾逗号
        // （`"date_imprint_active":false,}`），引擎的 JSON 解析器直接报
        // `params_delta: expected a string at byte N`，于是**每一次主渲染都失败**。
        val dateOn = dateActive
        val tail = mutableListOf("\"date_imprint_active\":$dateOn")
        if (dateOn) {
            val place = if (overscanActive) datePlacement else "frame"
            // 无片边时引擎按 `overscan_format` 决定版式：120 的日期只印在片缝（页边）上，
            // 没有片边就直接 return、一个字都不印（而且不报错，用户只会觉得"开了没反应"）。
            // 开源端此时会把 overscan_format 设成相机幅面；这里同样显式给 135，
            // 保证"开日期、不开片边"一定落在画面内。
            if (!overscanActive) tail += "\"overscan_format\":\"135\""
            tail += "\"date_imprint_style\":\"$dateStyle\""
            tail += "\"date_imprint_text\":${jsonStr(dateText)}"
            tail += "\"date_imprint_placement\":\"$place\""
            tail += "\"date_imprint_corner\":\"${dateCornerOnFrame()}\""
            tail += "\"date_imprint_size\":$dateSize"
            tail += "\"date_imprint_ev\":$dateEv"
            tail += "\"date_imprint_inset_x\":3.0"
            tail += "\"date_imprint_inset_y\":2.4"
            tail += "\"date_imprint_data_text\":\"\""
        }
        append(",")
        append(tail.joinToString(","))
        append("}")
        // [v0.8.95-fix2] 发出去之前先自己校验一遍：宁可在这里报错，也不要把畸形 JSON
        // 交给引擎（引擎只会回一句 "expected a string at byte N"，完全看不出是哪段坏的）。
        runCatching { org.json.JSONObject(this.toString()) }
            .onFailure {
                Diagnostics.log("delta", "JSON 非法: ${it.message} :: ${this.toString()}")
                android.util.Log.e("Deyva", "delta 非法: ${this}")
            }
    }

    // ------------------------------------------------------------------
    // [v0.8.97] 主渲染：单通道 + 合并 + 卡死自愈
    //
    // 老实现每次请求都 `Thread{...}.start(); join(25000)`：
    //   · 用户连点几个片边选项 → 立刻堆出 N 个线程，每个各等 25 秒；
    //   · 这些线程全在 `synchronized(renderGate)` 上死等，第一个卡住就全部陪葬；
    //   · 它们还各占一个 Dispatchers.Default 线程 → 缩略图、导入全部饿死。
    // 现象就是"换成不同片边全都没反应，接着导出也卡住"。
    //
    // 现在：一次只允许一个 main 渲染在飞，期间的请求只置一个 dirty 位，
    // 由在飞那次结束后用**最新参数**再跑一遍（中间态直接丢掉）。
    // 抢锁改成 tryLock：抢不到（上一轮已卡死）立刻返回，绝不陪葬。
    // ------------------------------------------------------------------
    val renderBusy = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val renderDirty = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val renderBusySince = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    val recovering = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var renderStuck by remember { mutableStateOf(false) }   // 某次渲染 join 超时（引擎不再回应）
    // [v0.8.99] 最后一次**渲染成功**的片幅。某个片幅要是必定把 GPU 卡死（现场日志里
    // 135 / 120 都是），连续的 25 秒超时会把整个 App 拖死 —— 连"关掉片边"都下不去。
    // 所以连续两次卡在同一个片幅上就自动回退到能用的那个，至少让用户还能继续操作。
    var lastGoodFormat by remember { mutableStateOf("135_half") }
    var stuckFormat by remember { mutableStateOf("") }
    var recoverCount by remember { mutableIntStateOf(0) }   // 连续自愈次数（渲染成功即清零）
    var lastDeltaKey by remember { mutableStateOf("") }   // 上一帧真正下发过的 delta（只由渲染线程读写）
    var lastDeltaSess by remember { mutableLongStateOf(0L) }

    // [v0.8.98] 片幅变了就用宿主裁好的像素重开 session（见 gateCropRect 的长注释）。
    // 只在裁切键变化时真裁真开，其余时候就是一次字符串比较 —— 每帧调用也很便宜。
    fun ensureGateSession(eng: SpektraEngine): Long {
        val px = photoData ?: return session
        val key = gateKey(px, overscanFormat, overscanActive)
        if (session != 0L && key == sessionCrop) return session
        val old = session
        session = 0L
        if (old != 0L) {
            // 与导入同一条规矩：抢不到渲染锁就不释放，宁可漏一次显存也不阻塞
            val freed = withRenderGate(1500) { runCatching { eng.sessionRelease(old) } } != null
            if (!freed) Diagnostics.log("engine", "旧 session 仍在渲染中，跳过释放（这次换幅不回收它的显存）")
        }
        val g = gateSource(px, overscanFormat, overscanActive)
        Diagnostics.log("engine", "换幅重开 session crop=${g.key.ifEmpty { "无" }} frame=${g.w}x${g.h}")
        val s = eng.open(g.px, g.w, g.h, 3, "{\"preview_long_edge\":1280}")
        if (s == 0L) { Diagnostics.log("engine", "换幅重开失败 ${eng.lastError()}"); return 0L }
        session = s
        sessionCrop = g.key
        sessionRotated = g.rotated
        return s
    }

    // 一次真实的渲染：不碰 renderBusy，只负责"下发 + 出画"
    fun renderPass(eng: SpektraEngine, sess: Long, reason: String, force: Boolean = false): Bitmap? {
        Diagnostics.log("render", "[$reason] ${filmVariant}/${printVariant}")
        val t0 = System.currentTimeMillis()
        val myEpoch = renderEpoch
        // 阶段标记：超时的时候要能一眼看出卡在 setParams 还是 render
        val stage = java.util.concurrent.atomic.AtomicReference("排队等锁")
        var result: Bitmap? = null
        val t = Thread {
            try {
                mainRenderPending = true
                setStep(1, false, true)
                val rot = sessionRotated          // 本次 session 是否转过 90°
                val delta = buildDelta()
                // 去重：参数与上一帧完全一致（且还是同一个 session）就不必再走一次 Pipeline 重建
                // （片边/日期任一字段变化都会触发全量重建，重复下发纯属浪费，还会被当成"卡住"）
                if (!force && delta == lastDeltaKey && sess == lastDeltaSess && preview != null) {
                    stage.set("skip")
                    Diagnostics.log("render", "[$reason] delta 与上一帧相同，跳过重渲")
                    setStep(1, true, false); setStep(2, true, false); setStep(3, true, false)
                    return@Thread
                }
                // ran[0] 用来看"锁到底抢没抢到"——block 里正常返回 null（渲染失败）和
                // 抢锁失败都是 null，必须分开判断，否则会误报"卡死"
                val ran = booleanArrayOf(false)
                withRenderGate(4000) {
                    ran[0] = true
                    stage.set("setParams")
                    val tA = System.currentTimeMillis()
                    val ret = eng.setParams(sess, delta)
                    val msA = System.currentTimeMillis() - tA
                    if (overscanActive) {
                        // [v0.8.98] 这条是"换片幅到底有没有下发成功"的判据：
                        // engine.format 变了 = 引擎收到了新片幅；没变 = 还在用旧参数
                        // （这时 canvas 也不会变，画面看起来就是"点了没反应"）。
                        val lay = runCatching { eng.overscanLayout(sess) }.getOrNull() ?: ""
                        val fmt = Regex("\"format\":\"([^\"]*)\"").find(lay)?.groupValues?.get(1) ?: "?"
                        val cw = Regex("\"canvas_w\":(\\d+)").find(lay)?.groupValues?.get(1) ?: "?"
                        val ch = Regex("\"canvas_h\":(\\d+)").find(lay)?.groupValues?.get(1) ?: "?"
                        Diagnostics.log("render", "下发后 engine.format=$fmt canvas=${cw}x$ch crop=${sessionCrop.ifEmpty { "全幅" }} ret=${ret.length}B")
                    }
                    stage.set("solve")
                    val tB = System.currentTimeMillis()
                    try { eng.solve(sess, "exposure") } catch (e: Exception) { Diagnostics.log("render", "solve 异常: ${e.message}") }
                    val msB = System.currentTimeMillis() - tB
                    setStep(1, true, false); setStep(2, false, true)
                    stage.set("render(live)")
                    val tC = System.currentTimeMillis()
                    val b = eng.renderToBitmap(sess, "live")
                    Diagnostics.log("render", "分阶段 setParams=${msA}ms solve=${msB}ms render=${System.currentTimeMillis() - tC}ms")
                    // [v0.8.99] 源图被转过 90° 的话，画布也转回来，用户看到的还是横图
                    val brot = if (rot) unrotate(b) else b
                    result = brot
                    lastDeltaKey = delta
                    lastDeltaSess = sess
                    b
                }
                if (!ran[0]) {
                    // 锁都被上一轮占着 —— 说明引擎里已有一次渲染卡死，直接放弃，别陪着等
                    Diagnostics.log("render", "[$reason] 抢不到渲染锁（上一轮可能已卡死），本次放弃")
                    return@Thread
                }
                if (result != null) { lastGoodFormat = overscanFormat; recoverCount = 0 }
                Diagnostics.log("render", "renderToBitmap(live) OK ${System.currentTimeMillis() - t0}ms ${result?.width}x${result?.height}")
                if (overscanActive && sess != 0L) {
                    try {
                        val ovs = eng.overscanLayout(sess)
                        Diagnostics.log("render", "OVSLAYOUT $ovs")
                    } catch (e: Exception) { /* 诊断失败不影响渲染 */ }
                }
                setStep(2, true, false); setStep(3, true, false)
            } catch (e: Exception) {
                Diagnostics.log("render", "异常(${stage.get()}): ${e.message} lastError=${runCatching { eng.lastError() }.getOrNull()}")
                // 把控件的 delta 也打出来：引擎只回 "expected a string at byte N" 时，
                // 没有原始 JSON 就完全无从定位（v0.8.95 的尾逗号就是这么埋进去的）。
                Diagnostics.log("render", "delta=${runCatching { buildDelta() }.getOrElse { "构建失败: ${it.message}" }}")
            } finally {
                mainRenderPending = false
            }
        }
        t.start(); t.join(25000)
        if (t.isAlive) {
            Diagnostics.log("render", "[$reason] 渲染超时(25s) 卡在 stage=${stage.get()}")
            renderStuck = true      // 交给看门狗重建引擎
            return null
        }
        if (renderEpoch != myEpoch) return null   // 期间换过引擎，别把上一代的画面盖上去
        return result
    }

    // ------------------------------------------------------------------
    // [v0.8.97] 卡死自愈：两级
    //
    // 引擎的卡死几乎都表现为「某次 render 永不返回」，而 spk_render 全程持有
    // session->lock，于是后面所有渲染、导出全都排在它后面 —— 这就是"必须退出软件重进"。
    //
    // 第一级（便宜）：只换 session。多数情况卡的是那把 session 锁，GPU 本身还活着，
    //   新建一个 session 就能继续画，不占额外显存。
    // 第二级（贵）：整台引擎重建（全新 Vulkan device）。一级也救不回来才走这步，
    //   把卡死的整条链路连同它的 session 一起丢弃。
    //
    // 两头都必须做到：**绝不去 release 那个卡死的 session** —— sessionRelease 要的正是
    // 那把放不出来的锁，会把自愈本身也拖死。宁可漏掉这一次显存。
    // ------------------------------------------------------------------
    fun recoverEngine(why: String, deep: Boolean) {
        if (!recovering.compareAndSet(false, true)) return
        try {
            Diagnostics.log("engine", "自愈${if (deep) "（重建引擎）" else "（换 session）"}：$why")
            // 旧锁可能被卡死的线程永久占着，直接换一把新的，新请求就不会排在尸体后面
            renderGate = java.util.concurrent.locks.ReentrantLock()
            mainRenderPending = false
            renderBusy.set(false)
            renderBusySince.set(0L)
            lastDeltaKey = ""
            val px = photoData
            val cur = engine

            if (!deep && cur != null && px != null) {
                // 一级：同引擎新 session
                session = 0L
                val g = gateSource(px, overscanFormat, overscanActive)
                val s = cur.open(g.px, g.w, g.h, 3, "{\"preview_long_edge\":1280}")
                Diagnostics.log("engine", "换 session=${s}${if (s == 0L) " " + cur.lastError() else ""}")
                if (s != 0L) {
                    session = s
                    sessionCrop = g.key
                    sessionRotated = g.rotated
                    renderPass(cur, s, "recover", force = true)?.let { preview = it }
                    status = "渲染已恢复"
                    return
                }
                Diagnostics.log("engine", "换 session 失败，改为重建引擎")
            }

            // 二级：整台引擎重建
            renderEpoch++
            val e = SpektraEngine(ctx)
            engine = e
            if (e.initError != null) {
                Diagnostics.log("engine", "重建失败：${e.initError}")
                return
            }
            session = 0L
            if (px != null) {
                val g = gateSource(px, overscanFormat, overscanActive)
                val s = e.open(g.px, g.w, g.h, 3, "{\"preview_long_edge\":1280}")
                Diagnostics.log("engine", "重建后 open=${s}${if (s == 0L) " " + e.lastError() else ""}")
                if (s != 0L) {
                    session = s
                    sessionCrop = g.key
                    sessionRotated = g.rotated
                    renderPass(e, s, "recover", force = true)?.let { preview = it }
                }
            }
            status = "渲染引擎已自动恢复"
        } catch (t: Throwable) {
            Diagnostics.log("engine", "自愈异常 ${t.message}")
        } finally { recovering.set(false) }
    }

    fun doRender(eng: SpektraEngine, sess: Long, reason: String): Bitmap? {
        // 已经有一次主渲染在飞：只记 dirty，等它回来再用最新参数补一遍。
        // 这样连点 8 次片边 = 最多 2 次真实渲染，而不是 8 个各等 25 秒的线程。
        if (!renderBusy.compareAndSet(false, true)) {
            renderDirty.set(true)
            Diagnostics.log("render", "[$reason] 已有渲染在飞，合并为一次补渲")
            return null
        }
        val myEpoch = renderEpoch
        renderBusySince.set(System.currentTimeMillis())
        var last: Bitmap? = null
        var pass = 0
        try {
            do {
                renderDirty.set(false)
                // 补渲时取**当前**的引擎/session：导入或自愈可能已经把旧的换掉了
                val e2 = engine ?: eng
                val s2 = if (session != 0L) session else sess
                last = renderPass(e2, s2, if (pass == 0) reason else "merged", force = pass == 0) ?: last
                pass++
                if (renderEpoch != myEpoch) break          // 期间自愈换过引擎，本代到此为止
            } while (renderDirty.get() && pass < 3)
        } finally {
            renderBusy.set(false)
            renderBusySince.set(0L)
        }
        return last
    }

    // [v0.8.97] 卡死看门狗：主渲染超过 26 秒还没回来（join 是 25 秒），
    // 说明引擎侧已经不会再回了，直接重建引擎把功能抢回来，而不是让用户杀进程。
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500)
            if (!renderStuck) continue
            renderStuck = false
            if (recoverCount >= 3) {
                Diagnostics.log("engine", "已连续自愈 3 次仍卡，需要重启应用")
                status = "渲染引擎异常，请重启应用"
            } else if (recoverCount >= 1 && overscanActive && stuckFormat == overscanFormat) {
                // [v0.8.99] 同一个片幅连卡两次 = 它在这台 GPU 上不可用：别再拿它去撞，
                // 直接退回到上次成功过的那个（没有就退到半幅），让 App 活下来。
                val back = if (lastGoodFormat != overscanFormat) lastGoodFormat else "135_half"
                Diagnostics.log("engine", "片幅 $overscanFormat 连续卡死，回退到 $back")
                overscanFormat = back
                stuckFormat = ""
                renderDirty.set(true)
                renderTick++
                status = "片幅 $overscanFormat 在当前设备上不可用，已自动回到 $back"
            } else {
                if (stuckFormat != overscanFormat) stuckFormat = overscanFormat
                recoverCount++
                // 第一次只换 session（便宜），第二次才重建整台引擎
                val deep = recoverCount > 1
                withContext(Dispatchers.Default) { recoverEngine("主渲染 25 秒无响应", deep) }
            }
        }
    }

    // 按需渲染一组型号的缩略图，复用同一 session，缩略图不做曝光求解以提速。
    // key = "film@print"（双维度）：胶片区渲染「各胶片 × 当前相纸」，相纸区渲染「当前胶片 × 各相纸」，
    // 因此切胶片/切相纸都会让对应组合 key 变化 → 缺失 → 重渲，缩略图色调始终反映当前胶片×相纸。
    // 缩略图用 thumbSrc(小源) 渲染、关闭颗粒/光晕/卤化/眩光等细节层、preview_long_edge=800——只反映色调。
    fun renderThumbs(eng: SpektraEngine, ts: Triple<FloatArray, Int, Int>, filmId: String, printId: String,
                     ids: List<Variant>, section: Int, shouldCancel: () -> Boolean): Map<String, Bitmap> {
        val out = mutableMapOf<String, Bitmap>()
        val t0 = System.currentTimeMillis()
        Diagnostics.log("thumb", "渲染 ${ids.size} 张缩略图 (section=$section film=$filmId print=$printId)")
        val s = eng.open(ts.first, ts.second, ts.third, 3, "{\"preview_long_edge\":800}")
        if (s == 0L) { Diagnostics.log("thumb", "open 失败 ${eng.lastError()}"); return out }
        // [v0.8.97] 改成 tryLock：主渲染若正卡死，缩略图**不能**陪着一起死等
        withRenderGate(6000) {
            for (v in ids) {
                // 主渲染优先：用户切胶片/相纸触发主渲染时，缩略图立即让位，避免饿死主渲染(25s超时)
                if (mainRenderPending) { Diagnostics.log("thumb", "让位主渲染，中断缩略图"); break }
                if (shouldCancel()) { Diagnostics.log("thumb", "取消渲染"); break }
                try {
                    // 胶片区：film_stock=各胶片, print_stock=当前相纸；相纸区：film_stock=当前胶片, print_stock=各相纸
                    // [v0.8.96] 胶片区按配对规则取纸：黑白胶片配彩纸会整张发橙，不是"色调不同"，
                    // 而是根本印不出来。所以黑白型号一律用它的银盐相纸渲缩略图。
                    val fs = if (section == 0) v.id else filmId
                    val ps = if (section == 0) paperFor(v.id, printId) else v.id
                    // 去碳层(CineStill)缩略图同样需 headroom_ev=0 跳过未移植的 spk_highlight_headroom kernel
                    val hs = if (fs.startsWith("cinestill_")) ",\"halation_headroom_ev\":0.0" else ""
                    // 相纸真实外观靠「表面光泽(glare)+纸基颗粒(grain)」体现：相纸区(8 张)保留这两层以真实显现各相纸差异；
                    // 胶片区(26 张)仍关细节层提速。卤化/定向成色是胶片侧，缩略图统一关闭。
                    val keepGlare = section == 1
                    val keepGrain = section == 1
                    eng.setParams(s, "{\"film_stock\":\"$fs\",\"print_stock\":\"$ps\"$hs,"
                        + "\"scan_film\":${isPositiveFilm(fs)},"
                        + "\"auto_exposure\":false,\"exposure_compensation_ev\":0.0,"
                        + "\"grain_active\":$keepGrain,\"halation_active\":false,\"dir_couplers_active\":false,\"glare_active\":$keepGlare,"
                        // [v0.8.94] 缩略图只反映"胶片×相纸"的色调，其余全部显式写死：
                        // 引擎参数是粘性的，少写一个字段就可能继承到上一次的状态
                        // （片边/日期/几何裁剪），缩略图看着就"变色/变形"了。
                        + "\"overscan_active\":false,\"date_imprint_active\":false,"
                        + "\"geometry_crop_x\":0,\"geometry_crop_y\":0,\"geometry_crop_w\":1,\"geometry_crop_h\":1,"
                        + "\"input_color_space\":\"${if (photoIsRaw) "ProPhoto RGB" else "sRGB"}\","
                        + "\"input_cctf_decoding\":${!photoIsRaw},\"output_color_space\":\"sRGB\"}")
                    val b = eng.renderToBitmap(s, "preview")
                    if (b != null) {
                        out["$fs@$ps"] = b
                        // [v0.8.94] 缩略图诊断：记下每张的平均色。若不同胶片/相纸的平均色
                        // 成片重复，说明引擎根本没换 stock（参数没生效），一眼就能看出来。
                        Diagnostics.log("thumb", "$fs@$ps avg=${avgColor(b)}")
                    }
                } catch (e: Exception) { Diagnostics.log("thumb", "${v.id} 失败: ${e.message}") }
            }
        }
        eng.sessionRelease(s)
        Diagnostics.log("thumb", "缩略图完成 ${out.size} 张 ${System.currentTimeMillis() - t0}ms")
        return out
    }

    // 主渲染优先补渲：只渲当前组缺失的缩略图；主渲染进行时 renderThumbs 内部会让位
    fun renderMissingThumbs(eng: SpektraEngine, ts: Triple<FloatArray, Int, Int>, section: Int, filmId: String, printId: String) {
        // [v0.8.97] 主渲染在飞时不要插队：补渲本身要抢锁，抢不到就白占一个线程
        if (renderBusy.get() || mainRenderPending) { return }
        val need = if (section == 1) PRINT_VARIANTS else FILM_VARIANTS
        val missing = need.filter {
            // 相纸区里印不了当前胶片的纸（黑白×彩纸）不渲：渲出来就是一片橙，白费时间还误导。
            // 反转片没有印相阶段（scan_film），所有相纸对它都一样，也不渲。
            if (section == 1 && (!canPrint(filmId, it.id) || isPositiveFilm(filmId))) return@filter false
            val k = if (section == 0) "${it.id}@${paperFor(it.id, printId)}" else "$filmId@${it.id}"
            thumbCache[k] == null
        }
        // [v0.8.96] 诊断：切 tab 前后缩略图到底缺不缺、缓存里有多少条。
        // 用户报"切到格式再切回来小图标就变色"，光看有没有重渲判断不了是缓存丢了
        // 还是根本没渲（两者表现一样：格子里显示的是原照片）。
        Diagnostics.log("thumb", "补渲 section=$section film=$filmId print=$printId 缺 ${missing.size}/${need.size}（缓存 ${thumbCache.size} 条）")
        if (missing.isEmpty()) return
        val myReq = thumbReq
        runCatching {
            val add = renderThumbs(eng, ts, filmId, printId, missing, section) { thumbReq != myReq }
            thumbCache = thumbCache + add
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
                    // 合并/跳过时返回 null，不能把已有画面清掉
                    doRender(e, s, "init")?.let { preview = it }
                    // 缩略图不在此渲染：用测试帧渲的会在导入后被真实照片覆盖，属无用功，交给下方懒加载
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
                    val decoded = if (photoIsRaw) {
                        decodeRawPhoto(ctx, pending, eng)?.also { Diagnostics.log("import", "RAW 解码成功(引擎 LibRaw)") }
                            ?: decodePhotoToFloat(ctx, pending)?.also { photoIsRaw = false }
                            ?: throw IllegalArgumentException("无法解码所选图片")
                    } else decodePhotoToFloat(ctx, pending)
                        ?: throw IllegalArgumentException("无法解码所选图片")
                    photoData = decoded; sourceW = decoded.second; sourceH = decoded.third
                    Diagnostics.log("import", "解码 OK ${decoded.second}x${decoded.third}")
                    // [v0.8.94] 日期后背的默认值取这张照片的拍摄日期（EXIF），用户手改过就不覆盖
                    if (dateTextAuto) dateText = exifDateText(ctx, pending)
                    // 生成缩略图专用小源（长边~600）：缩略图渲染用它，避免每次拿全尺寸 float open，显著降低内存与耗时
                    thumbSrc = downsampleFloat(decoded.first, decoded.second, decoded.third, 600)
                    // [v0.8.97] 释放旧 session 前先确认没有渲染卡在里面：
                    // `sessionRelease` 要的正是那次渲染占着的 session->lock，硬等就是"导入也卡住"。
                    // 抢不到渲染锁 → 说明有渲染在飞/已卡死 → 宁可不释放（泄漏一次显存）也不阻塞导入。
                    val oldSess = session
                    session = 0L
                    if (oldSess != 0L) {
                        val freed = withRenderGate(1500) { runCatching { eng.sessionRelease(oldSess) } } != null
                        if (!freed) Diagnostics.log("engine", "旧 session 仍在渲染中，跳过释放（这次导入不回收它的显存）")
                    }
                    // [v0.8.98] 片边若已开着，导入时就按当前片幅把门幅裁好再 open
                    // （引擎侧不再做几何裁切，原因见 gateCropRect 的长注释）
                    val gsrc = gateSource(decoded, overscanFormat, overscanActive)
                    if (gsrc.key.isNotEmpty())
                        Diagnostics.log("import", "按门幅预裁 ${decoded.second}x${decoded.third} -> ${gsrc.w}x${gsrc.h} (${gsrc.key})")
                    val s = eng.open(gsrc.px, gsrc.w, gsrc.h, 3, "{\"preview_long_edge\":1280}")
                    if (s == 0L) throw IllegalStateException("打开图片失败：${eng.lastError()}")
                    session = s
                    sessionCrop = gsrc.key
                    sessionRotated = gsrc.rotated
                    photoBmp = makeThumb(decoded.first, decoded.second, decoded.third, 1600)
                    setStep(0, true, false)
                    status = "已导入 ${decoded.second}×${decoded.third}，正在冲洗…"
                    val shot = doRender(eng, s, "import")
                    shot?.let { preview = it }
                    status = if (shot != null || preview != null) "冲洗完成" else "冲洗未完成，点'诊断'"
                } catch (t: Throwable) { status = "导入失败：${t.message}"; Diagnostics.log("import", "异常: ${t.message}") }
                finally { importBusy = false }
            }
        }
    }
    // 缩略图懒加载：依赖 section + 当前胶片/相纸，切胶片/切相纸都会让组合 key 失效而重渲（色调反映 胶片×相纸）。
    // 只渲当前 tab 对应组，用版本号让切 tab 取消过期渲染；importBusy 期间让位主渲染，避免抢锁饿死。
    // [v0.8.94] `tab` 也作为依赖：从「格式」切回「胶片与相纸」时会把上一次可能因主渲染
    // 让位而没渲完的缩略图补齐，避免格子里出现"没有效果、只有原照片"的空档。
    LaunchedEffect(section, thumbSrc, importBusy, filmVariant, printVariant, tab, series) {
        val ts = thumbSrc; val eng = engine
        if (ts != null && eng != null && !importBusy) {
            withContext(Dispatchers.Default) { runCatching { renderMissingThumbs(eng, ts, section, filmVariant, printVariant) } }
        }
    }

    val eng = engine
    // 去抖渲染：快速连续切换胶片/相纸时合并为最后一次渲染，避免每次 setParams(400-1500ms) 堆积卡顿
    LaunchedEffect(renderTick, filmVariant, printVariant, formatIdx, antihalationRemoved) {
        if (session != 0L && eng != null) {
            delay(250)
            withContext(Dispatchers.Default) {
                // [v0.8.98] 片幅变了要先按新门幅重开 session，否则引擎拿到的还是旧画幅
                val s2 = ensureGateSession(eng)
                doRender(eng, s2, "change")?.let { preview = it }
                // 主渲染完成后补渲被让位中断的缩略图
                thumbSrc?.let { ts -> renderMissingThumbs(eng, ts, section, filmVariant, printVariant) }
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
                // 预览 HDR 开关（iOS 玻璃胶囊，默认关）
                Box(Modifier.align(Alignment.TopEnd).padding(10.dp).clip(RoundedCornerShape(16.dp))
                    .background(Ios.glassBar).clickable { previewHdr = !previewHdr }
                    .padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (previewHdr) "● HDR" else "○ HDR", color = if (previewHdr) Orange else Ios.label2, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (progress.any { it.active } || progress.any { !it.done } && session != 0L) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    progress.forEach { s ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (s.done) "●" else if (s.active) "◐" else "○", color = if (s.done) Orange else if (s.active) Ios.orangeLight else Ios.label4, fontSize = 12.sp)
                            Text(s.label, color = if (s.done) Ios.blue else if (s.active) Ios.orangeLight else Ios.label4, fontSize = 8.sp)
                        }
                    }
                }
            }
            status?.let { Text(it, color = Ios.blue, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 16.dp)) }
            Text("${labelOf(filmVariant)} · ${labelOf(printVariant)}", color = Ios.label2, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp))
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
                            series = series, onSeries = { series = it },
                            filmVariant = filmVariant, onFilmVariant = { v ->
                                filmVariant = v
                                // 换胶片时按配对规则把相纸一起换掉（黑白 ↔ 彩纸会印成一片橙）
                                if (!canPrint(v, printVariant)) printVariant = paperFor(v, printVariant)
                                renderTick++
                            },
                            printVariant = printVariant, onPrintVariant = { printVariant = it; renderTick++ },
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
                                if (on) overscanFormat = osBestFormat(sourceW, sourceH)
                                overscanActive = on; renderTick++
                            },
                            overscanFormat = overscanFormat, onOverscanFormat = { overscanFormat = it; renderTick++ },
                            overscanFog = overscanFog, onOverscanFog = { overscanFog = it }, onOverscanFogCommit = { renderTick++ },
                            overscanLeaks = overscanLeaks, onOverscanLeaks = { overscanLeaks = it }, onOverscanLeaksCommit = { renderTick++ },
                            overscanGate = overscanGate, onOverscanGate = { overscanGate = it; renderTick++ },
                            overscanHoles = overscanHoles, onOverscanHoles = { overscanHoles = it; renderTick++ },
                            overscanCarrier = overscanCarrier, onOverscanCarrier = { overscanCarrier = it; renderTick++ },
                            onReseed = { overscanCameraSeed = 1 + (Math.random() * 1e6).toInt(); overscanFrameSeed = 1 + (Math.random() * 1e6).toInt(); renderTick++ },
                            // [v0.8.94] 边码（片边上的胶片名/型号字）
                            edgeText = edgeTextCustom, edgeAutoText = edgeTextFor(filmVariant, overscanFormat),
                            onEdgeText = { edgeTextCustom = it; renderTick++ },
                            frameNumber = frameNumber, onFrameNumber = { frameNumber = it; renderTick++ },
                            // [v0.8.94] 日期后背
                            dateActive = dateActive, onDateActive = { dateActive = it; renderTick++ },
                            dateStyle = dateStyle, onDateStyle = { dateStyle = it; renderTick++ },
                            dateText = dateText, onDateText = { dateText = it; dateTextAuto = false; renderTick++ },
                            datePlacement = datePlacement, onDatePlacement = { datePlacement = it; renderTick++ },
                            dateCorner = dateCorner, onDateCorner = { dateCorner = it; renderTick++ },
                            dateSize = dateSize, onDateSize = { dateSize = it }, onDateSizeCommit = { renderTick++ },
                            dateEv = dateEv, onDateEv = { dateEv = it }, onDateEvCommit = { renderTick++ },
                            canRebate = overscanActive,
                            reduceMotion = reduceMotion,
                        )
                    }
                }
            }
            var showMore by remember { mutableStateOf(false) }
            // 底部工具栏 = 控制层，圆角毛玻璃卡片（与顶栏/按钮统一圆角语言）
            Box(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 8.dp)) {
                Row(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(18.dp)).background(Ios.glassBar).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("↺", color = Color.White, fontSize = 20.sp, modifier = Modifier.clickable {
                    exposureEv = 0f; halationAmount = 1f; grainAmount = 1f; antihalationRemoved = false; formatIdx = 2
                    renderTick++
                    // 缩放/平移归位（流体）
                    animScope.launch { scaleAnim.snapTo(1f); panAnim.snapTo(Offset.Zero) }
                })
                Spacer(Modifier.width(24.dp))
                Text("…", color = Color.White, fontSize = 20.sp, modifier = Modifier.clickable { showMore = true })
                Spacer(Modifier.width(24.dp))
                Text("⧉", color = Color.White, fontSize = 20.sp, modifier = Modifier.clickable {
                    val bmp = preview
                    if (bmp != null) {
                        val r = Exporter.encodeAndSave(ctx, bmp, ExportFormat.PNG, "sRGB", 100, true, "copy", "Deyva 复制")
                        status = if (r.first) "已复制一份到相册" else "复制失败"
                    } else status = "暂无成片可复制"
                })
                Spacer(Modifier.weight(1f))
                Box(Modifier.background(Orange, RoundedCornerShape(14.dp)).clickable { if (session != 0L) showExport = true }.padding(horizontal = 28.dp, vertical = 12.dp)) {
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
                            Text("分享当前成片", color = Ios.blue, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp).clickable {
                                showMore = false
                                val p = preview
                                if (p == null) { status = "还没有可分享的成片，请先冲洗照片"; return@clickable }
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
                            })
                            Spacer(Modifier.height(2.dp))
                            // 保存配方：记录当前胶片+相纸到"最近配方"
                            Text("保存配方：${labelOf(filmVariant)} + ${labelOf(printVariant)}", color = Ios.blue, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp).clickable {
                                showMore = false
                                savedRecipe = "已保存：${labelOf(filmVariant)} + ${labelOf(printVariant)}"
                                status = "已保存配方：${labelOf(filmVariant)} + ${labelOf(printVariant)}"
                            })
                            Spacer(Modifier.height(2.dp))
                            Text("关于 Deyva", color = Ios.blue, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp).clickable {
                                showMore = false
                                status = "Deyva v0.8.97 · 移植自开源 spektrafilm 光谱物理引擎 · GPL-3.0"
                            })
                        }
                    },
                    confirmButton = { TextButton({ showMore = false }) { Text("关闭", color = Orange) } })
            }
        }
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
                            onExport = { fmt, color, sizeL, q, saveDest, onDone ->
                                val eng = engine; val sess = session
                                if (eng == null || sess == 0L) { status = "引擎未就绪，无法导出"; onDone(); return@ExportPanel }
                                exporting = true; exportOk = null
                                exportInfo = "IMG_${System.currentTimeMillis() / 1000 % 100000}.${fmt.ext}"
                                Thread {
                                    // [v0.8.97] 导出**必须在自己的 session 上做**。
                                    // 原来复用预览 session：只要预览那边有一次渲染卡在 Vulkan 里，
                                    // 它就一直持有 `session->lock`，导出会永远等在这把锁上 ——
                                    // 日志里"开始导出"之后再无下文，就是这个原因。
                                    var expSess = 0L
                                    try {
                                        Diagnostics.log("export", "开始导出 fmt=${fmt.label} color=$color size=$sizeL q=$q dest=$saveDest")
                                        // 整段引擎调用都要过渲染锁：引擎内部只有一套 Vulkan 队列，
                                        // 和预览渲染并发写会直接写坏命令缓冲。抢不到锁就明确失败，绝不无限等。
                                        var expRot = false
                                        val fullRaw = withRenderGate(30000) {
                                            val px = photoData
                                            if (px != null) {
                                                // 导出同样要用门幅裁好的源，否则出片画幅和预览不一致
                                                val g = gateSource(px, overscanFormat, overscanActive)
                                                expRot = g.rotated
                                                expSess = eng.open(g.px, g.w, g.h, 3, "{}")
                                                Diagnostics.log("export", "独立导出 session=${expSess}${if (expSess == 0L) " " + eng.lastError() else ""}")
                                            }
                                            val useSess = if (expSess != 0L) expSess else sess
                                            // 独立 session 上没有预览那边的参数，必须把整份配方（含片边/日期/扫描模式）重发
                                            val base = buildDelta()
                                                .replace("\"output_color_space\":\"sRGB\"", "\"output_color_space\":\"$color\"")
                                            val cfg = base.substring(0, base.length - 1) + ",\"output_cctf_encoding\":true}"
                                            setStep(1, true, false); setStep(2, false, true)
                                            eng.setParams(useSess, cfg)
                                            eng.renderToBitmap(useSess, "full")
                                        }
                                        // [v0.8.99] 与预览同一条规矩：源图转过 90°，成片也要转回来
                                        val full = if (expRot) unrotate(fullRaw) else fullRaw
                                        if (full == null) {
                                            Diagnostics.log("export", "full 渲染失败 抢锁超时或引擎错误 ${eng.lastError()}")
                                            exportOk = false; status = "导出失败：渲染引擎忙，请稍后重试（或正在自动恢复）"; onDone(); return@Thread
                                        }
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
                                        val name = "IMG_${System.currentTimeMillis() / 1000 % 100000}"
                                        if (saveDest == 2) {
                                            // 共享：编码到缓存文件后调系统分享，不落相册/文件
                                            val f = File(ctx.cacheDir, "$name.${fmt.ext}")
                                            val hb = hdrBytes
                                            val ok = runCatching {
                                                val bos = ByteArrayOutputStream()
                                                if (hb != null) bos.write(hb)
                                                else when (fmt) {
                                                    ExportFormat.JPEG -> out.compress(Bitmap.CompressFormat.JPEG, q, bos)
                                                    ExportFormat.PNG -> out.compress(Bitmap.CompressFormat.PNG, 100, bos)
                                                    ExportFormat.TIFF -> { bos.write(Exporter.tiffBytes(out, 16)); true }
                                                    ExportFormat.UHDR_JPEG -> true
                                                }
                                                FileOutputStream(f).use { it.write(bos.toByteArray()) }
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
                                                val nowS = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date())
                                                val meta = "胶片: ${labelOf(filmVariant)} · 相纸: ${labelOf(printVariant)}\n曝光: ${"%.1f".format(exposureEv)} EV\n颗粒: ${"%.2f".format(grainAmount)}×\n光晕: ${"%.2f".format(halationAmount)}×\n移除防光晕层: ${if (antihalationRemoved) "是" else "否"}\n色彩: $color\n尺寸: ${out.width}×${out.height}\n冲洗于: $nowS"
                                                val (ok, actualExt) = Exporter.encodeAndSave(ctx, out, fmt, color, q, saveDest == 0, name, meta)
                                                setStep(4, true, false)
                                                Diagnostics.log("export", "保存 ok=$ok 实际格式=$actualExt ${out.width}x${out.height}")
                                                val dest = if (saveDest == 0) "照片" else "文件"
                                                exportInfo = "$name.$actualExt · ${out.width}×${out.height} · $color · 已存入“$dest”"
                                                exportOk = ok
                                                status = if (ok) "已导出成片（${fmt.label}→${actualExt}·${out.width}×${out.height}）" else "导出失败"
                                            }
                                        }
                                    } catch (e: Exception) {
                                        Diagnostics.log("export", "异常 ${e.message}")
                                        exportOk = false; status = "导出失败：${e.message}"
                                    } finally {
                                        if (expSess != 0L) runCatching { eng.sessionRelease(expSess) }
                                        onDone()
                                    }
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
    Column(Modifier.fillMaxWidth().padding(start = 10.dp, top = 8.dp, end = 10.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(18.dp)).background(Ios.glassBar).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("照片", color = Color.White, fontSize = 16.sp, modifier = Modifier.clickable { onPickPhoto() })
            Spacer(Modifier.width(24.dp))
            Text("冲洗", color = if (tab == 0) Orange else Color.White, fontSize = 16.sp, fontWeight = if (tab == 0) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.clickable { onDevelop() })
            Text("编辑", color = if (tab == 1) Orange else Color.White, fontSize = 16.sp, fontWeight = if (tab == 1) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(start = 20.dp).clickable { onEdit() })
            Spacer(Modifier.weight(1f))
            Text("相册", color = Orange, fontSize = 13.sp, modifier = Modifier.clickable { onGallery() })
            Text(" 诊断", color = Ios.blue, fontSize = 13.sp, modifier = Modifier.clickable { onDiagnose() })
        }
    }
}

@Composable
fun FilmPaperTab(
    thumbCache: Map<String, Bitmap>, fallbackBmp: Bitmap?,
    section: Int, onSection: (Int) -> Unit,
    series: String, onSeries: (String) -> Unit,
    filmVariant: String, onFilmVariant: (String) -> Unit,
    printVariant: String, onPrintVariant: (String) -> Unit,
    exposureEv: Float, onEvChange: (Float) -> Unit, onEvCommit: () -> Unit,
    reduceMotion: Boolean,
) {
    // section = 0 胶片, 1 相纸；series 为当前选中的品牌系列（"全部"显示该 tab 下所有型号）。
    // [v0.8.94] series 由屏幕级持有：放在这里 remember 会随切 Tab 一起被丢掉。
    val groups = if (section == 0) FILM_GROUPS else PRINT_GROUPS
    val activeVariant = if (section == 0) filmVariant else printVariant
    val variants = if (series == "全部") groups.flatMap { it.variants }
                    else groups.firstOrNull { it.name == series }?.variants ?: emptyList()
    Column(Modifier.fillMaxWidth().fillMaxHeight().background(Ios.panel).padding(vertical = 3.dp)) {
        // 胶片·全部 / 相纸·全部 分段控制（对齐 iOS 截图：选中白底黑字胶囊、未选中深色灰字）
        SegmentedControl(
            selected = section,
            options = listOf("胶片·全部" to 0, "相纸·全部" to 1),
            onSelect = { onSection(it); onSeries("全部") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
        )
        // 品牌系列 chips（第三层分组）——胶囊式，字号加大、点按区加大，避免误触
        LazyRow(Modifier.padding(top = 6.dp), contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Box(Modifier.clip(RoundedCornerShape(18.dp))
                    .background(if (series == "全部") Orange else Ios.panel)
                    .clickable { onSeries("全部") }.padding(horizontal = 16.dp, vertical = 9.dp)) {
                    Text("全部", color = if (series == "全部") Color.White else Ios.label2, fontSize = 13.sp,
                         fontWeight = if (series == "全部") androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal)
                }
            }
            items(groups, key = { it.name }) { g ->
                Box(Modifier.clip(RoundedCornerShape(18.dp))
                    .background(if (series == g.name) Orange else Ios.panel)
                    .clickable { onSeries(g.name) }.padding(horizontal = 16.dp, vertical = 9.dp)) {
                    Text(g.name, color = if (series == g.name) Color.White else Ios.label2, fontSize = 13.sp,
                         fontWeight = if (series == g.name) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal)
                }
            }
        }
        // [v0.8.96] 反转片没有印相阶段，相纸对它一律无效 —— 与其让用户点一堆没反应的纸，
        // 不如直接说清楚（引擎侧对应 io.scan_film = true）。
        if (section == 1 && isPositiveFilm(filmVariant)) {
            Text("反转片已经是正像，直接扫描、不经过相纸", color = Ios.label3, fontSize = 10.sp,
                 modifier = Modifier.padding(horizontal = 14.dp, vertical = 1.dp))
        }
        // 型号网格缩略图（厚片 + 型号名）—— weight 占满剩余空间，给预览框更多位置；滑杆固定在底部
        if (variants.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("该系列暂无型号", color = Ios.label3, fontSize = 11.sp)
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
                    // [v0.8.96] 相纸区里"印不了这个胶片"的纸置灰不可点：黑白胶片配彩纸、
                    // 彩色胶片配银盐纸，物理上就没有对应的滤色片组，印出来只会是一片橙。
                    // 反转片（正像）没有印相阶段，所有相纸都无效，同样置灰。
                    // 点胶片时会自动配好纸，所以这里只是把不成立的组合挡在门外。
                    val compat = section == 0 || (canPrint(filmVariant, v.id) && !isPositiveFilm(filmVariant))
                    // 关键：按 section 路由——胶片区点胶片(→film_stock)，相纸区点相纸(→print_stock)
                    val onClick = { if (section == 0) onFilmVariant(v.id) else onPrintVariant(v.id) }
                    // 选中态用弹簧动画：背景色、描边宽度、轻微放大（流体、可中断；reduceMotion 时降级）
                    val bg by animateColorAsState(if (sel) Ios.panelRaised else Ios.panel, fluidSpec(reduceMotion))
                    val borderW by animateDpAsState(if (sel) 1.5.dp else 0.dp, fluidSpec(reduceMotion))
                    val borderC by animateColorAsState(if (sel) Orange else Color.Transparent, fluidSpec(reduceMotion))
                    val cardScale by animateFloatAsState(if (sel) 1.06f else 1f, fluidSpec(reduceMotion))
                    Column(
                        Modifier.padding(3.dp).clip(RoundedCornerShape(12.dp))
                            .graphicsLayer { scaleX = cardScale; scaleY = cardScale; alpha = if (compat) 1f else 0.3f }
                            .background(bg)
                            .border(borderW, borderC, RoundedCornerShape(12.dp))
                            .clickable(enabled = compat, onClick = onClick).padding(5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // key 与渲染一致：胶片区=「胶片@该胶片实际用的相纸」，相纸区=「当前胶片@相纸」，
                        // 保证缩略图反映的是真正会被渲染的那个组合（黑白片用银盐纸渲，不会显示成橙色）。
                        Thumb(thumbCache, fallbackBmp,
                            if (section == 0) "${v.id}@${paperFor(v.id, printVariant)}" else "$filmVariant@${v.id}",
                            52, disabled = !compat)
                        Spacer(Modifier.height(3.dp))
                        Text(v.label, color = if (sel) Orange else if (compat) Color.White else Ios.label3,
                             fontSize = 9.sp, maxLines = 1, textAlign = TextAlign.Center)
                    }
                }
            }
            // 底部渐变淡出遮罩：被裁剪的残行柔和隐去，不再硬切
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(44.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Ios.panel))))
        }
        }
        // 胶片曝光滑杆 —— 固定贴在底部，缩略图网格用尽上方空间（苹果式刻度条：当前刻度上浮 + 跨刻度震动）
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 0.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("胶片曝光", color = Color.White, fontSize = 12.sp)
            Spacer(Modifier.weight(1f)); Text("%.1f EV".format(exposureEv), color = Color.White, fontSize = 12.sp)
        }
        TickerSlider(value = exposureEv, onValueChange = onEvChange, onValueChangeFinished = onEvCommit,
            valueRange = -3f..3f, snapStep = 0.25f, majorStep = 1f, reduceMotion = reduceMotion,
            modifier = Modifier.padding(horizontal = 14.dp))
    }
}

@Composable
fun Thumb(cache: Map<String, Bitmap>, fallback: Bitmap?, id: String, edge: Int, disabled: Boolean = false) {
    val bmp = cache[id]
    // 方形框 + centerCrop：取照片中间局部放大填满，避免整张图缩进小框后颜色糊成一团；
    // 这样每种胶片/相纸在缩略图上的色调差异（中间主体区域）更明显，便于初学者分辨。
    val m = Modifier.width(edge.dp).height(edge.dp).clip(RoundedCornerShape(14.dp))
    // [v0.8.96] 印不了的组合（黑白片 × 彩纸）不渲也不画原图，只留一个空槽，
    // 免得用户以为是"这张纸效果很怪"。
    if (disabled) {
        Box(m.background(Ios.label4.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
            Text("—", color = Ios.label4, fontSize = 14.sp)
        }
        return
    }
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
    onReseed: () -> Unit,
    // [v0.8.94] 边码文字 + 帧号（RFC-032 edge_text / frame_number）
    edgeText: String, edgeAutoText: String, onEdgeText: (String) -> Unit,
    frameNumber: Int, onFrameNumber: (Int) -> Unit,
    // [v0.8.94] 日期后背（RFC-031）
    dateActive: Boolean, onDateActive: (Boolean) -> Unit,
    dateStyle: String, onDateStyle: (String) -> Unit,
    dateText: String, onDateText: (String) -> Unit,
    datePlacement: String, onDatePlacement: (String) -> Unit,
    dateCorner: String, onDateCorner: (String) -> Unit,
    dateSize: Float, onDateSize: (Float) -> Unit, onDateSizeCommit: () -> Unit,
    dateEv: Float, onDateEv: (Float) -> Unit, onDateEvCommit: () -> Unit,
    canRebate: Boolean,
    reduceMotion: Boolean,
) {
    Column(Modifier.fillMaxWidth().fillMaxHeight().verticalScroll(rememberScrollState()).background(Ios.panel).padding(vertical = 8.dp)) {
        Row(Modifier.padding(horizontal = 12.dp)) {
            FORMATS.forEachIndexed { i, f ->
                val active = i == formatIdx
                Column(Modifier.padding(end = 8.dp).border(if (active) 2.dp else 0.dp, if (active) Orange else Color.Transparent, RoundedCornerShape(12.dp))
                    .clickable { onFormat(i) }.padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(f, color = if (active) Orange else Color.White, fontSize = 11.sp, textAlign = TextAlign.Center)
                }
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
            modifier = Modifier.padding(horizontal = 12.dp))
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("光晕", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f)); Text("%.2f×".format(halation), color = Color.White, fontSize = 13.sp)
        }
        TickerSlider(value = halation, onValueChange = onHalationChange, onValueChangeFinished = onHalationCommit,
            valueRange = 0f..4f, snapStep = 0.2f, majorStep = 1f, reduceMotion = reduceMotion,
            modifier = Modifier.padding(horizontal = 12.dp))

        // ---- 片边（Overscan，引擎真实实现）----
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Ios.label4)
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("片边 Overscan", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Switch(checked = overscanActive, onCheckedChange = onOverscanActive)
        }
        if (overscanActive) {
            // 格式（开源 kFormats 的常用子集，完整标识、不缩写）
            val osFormats = listOf("135", "135 Half", "120 6×6", "120 6×7", "120 6×9", "120 6×12")
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                osFormats.forEach { f ->
                    val active = overscanFormat == osFormatKey(f)
                    Text(f, color = if (active) Orange else Color.White, fontSize = 12.sp,
                        modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (active) Ios.panelRaised else Color.Transparent)
                            .border(if (active) 1.dp else 0.dp, if (active) Orange else Color.Transparent, RoundedCornerShape(10.dp))
                            .clickable { onOverscanFormat(osFormatKey(f)) }.padding(horizontal = 12.dp, vertical = 7.dp))
                }
            }
            // 片边雾（卷筒边缘的雾化曝光）
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("片边雾 Edge Fog", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f)); Text("%.1f".format(overscanFog), color = Color.White, fontSize = 13.sp)
            }
            TickerSlider(value = overscanFog, onValueChange = onOverscanFog, onValueChangeFinished = onOverscanFogCommit,
                valueRange = 0f..4f, snapStep = 0.1f, majorStep = 1f, reduceMotion = reduceMotion,
                modifier = Modifier.padding(horizontal = 12.dp))
            // 漏光（卷筒漏光）
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("漏光 Light Leak", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f)); Text("%.1f".format(overscanLeaks), color = Color.White, fontSize = 13.sp)
            }
            TickerSlider(value = overscanLeaks, onValueChange = onOverscanLeaks, onValueChangeFinished = onOverscanLeaksCommit,
                valueRange = 0f..4f, snapStep = 0.1f, majorStep = 1f, reduceMotion = reduceMotion,
                modifier = Modifier.padding(horizontal = 12.dp))
            // 片门 / 齿孔 / 载体（开源 gate 族 / holes / carrier 枚举）
            OverscanSegRow("片门 Gate", listOf("auto", "square", "rounded", "eared", "shouldered", "kicked"),
                overscanGate, onOverscanGate)
            OverscanSegRow("齿孔 Holes", listOf("white", "black"), overscanHoles, onOverscanHoles)
            OverscanSegRow("载体 Carrier", listOf("none", "black", "open"), overscanCarrier, onOverscanCarrier)
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("随机种子 Reseed", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                Text("换卷", color = Orange, fontSize = 13.sp, modifier = Modifier
                    .clip(RoundedCornerShape(9.dp)).background(Ios.panelRaised)
                    .clickable { onReseed() }.padding(horizontal = 14.dp, vertical = 7.dp))
            }
            // ---- [v0.8.94] 边码：片边上印的胶片型号字（引擎不猜文字，宿主给什么印什么）----
            EdgeTextField(edgeText, edgeAutoText, onEdgeText)
            // ---- [v0.8.94] 帧号：0 = 由帧种子随机（老行为），1..99 = 指定这张是第几格 ----
            NumberStepper("帧号 Frame No.", frameNumber, 0, 99, onFrameNumber)
        }
        // ---- [v0.8.94] 日期后背（RFC-031）：日期/拍摄数据印在画面上或片缝上 ----
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Ios.label4)
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("日期后背 Date Back", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Switch(checked = dateActive, onCheckedChange = onDateActive)
        }
        if (dateActive) {
            OverscanSegRow("字体 Face", listOf("lcd", "dots", "data"), dateStyle, onDateStyle)
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("日期文本", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.width(10.dp))
                OutlinedTextField(
                    value = dateText, onValueChange = onDateText, singleLine = true,
                    textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 13.sp),
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp),
                )
            }
            OverscanSegRow("位置 Where", if (canRebate) listOf("frame", "rebate") else listOf("frame"),
                datePlacement, onDatePlacement)
            OverscanSegRow("角 Corner", listOf("br", "bl", "tr", "tl"), dateCorner, onDateCorner)
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("字号 Size", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f)); Text("%.2f×".format(dateSize), color = Color.White, fontSize = 13.sp)
            }
            TickerSlider(value = dateSize, onValueChange = onDateSize, onValueChangeFinished = onDateSizeCommit,
                valueRange = 0.4f..3f, snapStep = 0.1f, majorStep = 1f, reduceMotion = reduceMotion,
                modifier = Modifier.padding(horizontal = 12.dp))
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("亮度 EV", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f)); Text("%+.1f".format(dateEv), color = Color.White, fontSize = 13.sp)
            }
            TickerSlider(value = dateEv, onValueChange = onDateEv, onValueChangeFinished = onDateEvCommit,
                valueRange = -2f..8f, snapStep = 0.5f, majorStep = 2f, reduceMotion = reduceMotion,
                modifier = Modifier.padding(horizontal = 12.dp))
        }
    }
}

/** 边码输入框：留空 = 跟随胶片自动（占位符显示自动值）。 */
@Composable
fun EdgeTextField(value: String, auto: String, onValue: (String) -> Unit) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("边码 Edge Print", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            if (value.isNotBlank())
                Text("恢复自动", color = Orange, fontSize = 11.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Ios.panelRaised)
                        .clickable { onValue("") }.padding(horizontal = 8.dp, vertical = 4.dp))
        }
        OutlinedTextField(
            value = value, onValueChange = onValue, singleLine = true,
            placeholder = { Text(auto.ifBlank { "（该胶片无边码）" }, color = Ios.label3, fontSize = 13.sp) },
            textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 13.sp),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp), shape = RoundedCornerShape(10.dp),
        )
    }
}

/** 整数步进器：用于帧号（0 显示为「自动」）。 */
@Composable
fun NumberStepper(title: String, value: Int, lo: Int, hi: Int, onChange: (Int) -> Unit) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Color.White, fontSize = 13.sp)
        Spacer(Modifier.weight(1f))
        Text("−", color = Orange, fontSize = 16.sp, modifier = Modifier
            .clip(RoundedCornerShape(8.dp)).background(Ios.panelRaised)
            .clickable { onChange((value - 1).coerceIn(lo, hi)) }.padding(horizontal = 12.dp, vertical = 2.dp))
        Text(if (value <= 0) "自动" else "$value", color = Orange, fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 10.dp))
        Text("+", color = Orange, fontSize = 16.sp, modifier = Modifier
            .clip(RoundedCornerShape(8.dp)).background(Ios.panelRaised)
            .clickable { onChange((value + 1).coerceIn(lo, hi)) }.padding(horizontal = 12.dp, vertical = 2.dp))
    }
}

// 片边格式显示名 -> 引擎 kFormats 键
private fun osFormatKey(label: String): String = when (label) {
    "135 Half" -> "135_half"
    "120 6×6" -> "120_6x6"
    "120 6×7" -> "120_6x7"
    "120 6×9" -> "120_6x9"
    "120 6×12" -> "120_6x12"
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

// [v0.8.99] 引擎 kFormats 里的 (across, along) 原值，单位 mm —— 跨片宽 / 沿片长。
// 注意 across 不一定大于 along：半幅门是 24 跨 × 18 沿（在片上是竖的），
// 所以这里不能用 min/max 猜，必须照抄表。engine 的 `L.vertical` 判据用的是 across。
private fun osGateDims(format: String): Pair<Double, Double> = when (format) {
    "135_half" -> 24.0 to 18.0
    "120_645"  -> 56.0 to 41.5
    "120_6x6"  -> 56.0 to 56.0
    "120_6x7"  -> 56.0 to 69.5
    "120_6x8"  -> 56.0 to 76.0
    "120_6x9"  -> 56.0 to 84.0
    "135_xpan" -> 24.0 to 65.0
    "120_6x12" -> 56.0 to 112.0
    "120_6x17" -> 56.0 to 168.0
    else       -> 24.3 to 36.25        // "135"
}

// 开片边时按当前照片比例自动选最接近的 gate 格式，让照片几乎不被裁切（片边仍引擎真实）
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
// [v0.8.98] 门幅裁切改在**宿主**做，不再交给引擎的 geometry 节点。
//
// 根因（2026-11-03 定位）：引擎的 geometry 节点是唯一使用 double-float 精度
// (`spk_geometry_resample_df`) 的地方。这个核在 Adreno 830 上第一次投放就会
// 把 GPU 卡死 —— 之后所有 submit 都排在一个再也不回来的队列后面，表现就是
// "点了没反应，然后整个渲染通道瘫痪，必须杀进程"。
//
// 为什么只有 135 Half 能用：照片是 4:3，只有半幅门（24×18）也是 4:3，
// 于是 `geometry_crop_*` 算出来恰好是恒等，`is_identity()` 让节点整个跳过；
// 换成 135 / 120 任何别的片幅，比例对不上 → 产生裁切 → 节点跑起来 → 卡死。
// 日志里所有成功的片边渲染 `gc` 都是 [0,0,1,1]，就是这个规律的证据。
//
// 改法：先在宿主把源图按门幅长宽比居中裁到最大内接矩形，再交给引擎 open。
// 引擎看到的 frame 本身就是门幅比例，`geometry_crop_*` 永远发恒等，
// 那个核一次都不会被投放 —— 既修好"换片幅没反应"，也顺带把卡死根掉。
// ---------------------------------------------------------------------------
class GateSrc(val px: FloatArray, val w: Int, val h: Int, val key: String, val rotated: Boolean)

/** 按门幅长宽比居中裁到最大内接矩形（整数像素）。null = 无需裁切。 */
private fun gateCropRect(w: Int, h: Int, format: String): IntArray? {
    if (w <= 0 || h <= 0) return null
    val gate = osGateRatio(format)                       // 长边 / 短边，>= 1
    val longSide = maxOf(w, h)
    val shortSide = minOf(w, h)
    val cur = longSide.toDouble() / shortSide.toDouble()
    if (kotlin.math.abs(cur / gate - 1.0) <= 0.004) return null   // 已经够接近，不裁
    val newLong = if (cur > gate) (shortSide * gate).toInt() else longSide
    val newShort = if (cur > gate) shortSide else (longSide / gate).toInt()
    val cw = if (w >= h) newLong else newShort
    val ch = if (w >= h) newShort else newLong
    if (cw <= 0 || ch <= 0 || (cw == w && ch == h)) return null
    return intArrayOf((w - cw) / 2, (h - ch) / 2, cw, ch)
}

// ---------------------------------------------------------------------------
// [v0.8.99] 让引擎永远走「纵向」布局：横向前把源图转 90°。
//
// 为什么：引擎的 `overscan_layout` 用
//     L.vertical = |img_w - across| < |img_h - across| && |img_w - img_h| > 1e-6
// 决定胶卷在画面里是竖着还是横着，而这两条分支在绘制上是两套（A 矩阵、canvas 长宽、
// gate_along/across 全不同）。现场日志里唯一能出图的片幅 135 Half 恰好是**唯一**
// vertical=true 的那个（半幅门在片上是竖的），135 / 120 全是横向 —— 全部把 GPU 卡死，
// 连换引擎都复现。也就是说：Adreno 830 上「横向」这条路走不通。
//
// 所以宿主在交给引擎之前把原图顺时针转 90°，帧就变成竖的了，引擎于是选出
// vertical=true，走那条已经验证能跑的分支；出图后宿主再逆时针转回来。
// 画幅比例、像素尺寸、分辨率都不变（px 由长边算，转 90° 长边不变），
// 只是把「横向布局」这件事交给宿主的旋转来做。
//
// 正方形门（6×6）两边相等，引擎的规则必然选横向，转也没用 —— 只能原样送。
// ---------------------------------------------------------------------------

/** 这个帧转 90° 之后引擎会不会选出纵向布局？ */
private fun gateRotateHelps(w: Int, h: Int, format: String): Boolean {
    if (w <= 0 || h <= 0 || w == h) return false          // 方形帧：转完还是一样，白费
    val (across, along) = osGateDims(format)
    val px = maxOf(across, along) / maxOf(w, h).toDouble()   // 与 engine 的 pixel_size_um_ 同一条公式
    val dw = kotlin.math.abs(w * px - across)                // 不转：宽离 across 多远
    val dh = kotlin.math.abs(h * px - across)                // 不转：高离 across 多远
    if (dw < dh) return false                                // 已经是纵向，别动
    return dh < dw                                           // 转 90° 后宽高互换 → 变成纵向
}

private class GatePlan(val rect: IntArray?, val rotate: Boolean) {
    val key: String =
        if (rect == null && !rotate) ""
        else (rect?.joinToString(",") ?: "0,0,0,0") + (if (rotate) "|r" else "")
}

/** 只算计划，不分配像素（渲染循环里每帧都会调，不能为此拷 70MB）。 */
private fun gatePlan(src: Triple<FloatArray, Int, Int>, format: String, on: Boolean): GatePlan {
    if (!on) return GatePlan(null, false)
    val rect = gateCropRect(src.second, src.third, format)
    val cw = rect?.get(2) ?: src.second
    val ch = rect?.get(3) ?: src.third
    return GatePlan(rect, gateRotateHelps(cw, ch, format))
}

private fun gateKey(src: Triple<FloatArray, Int, Int>, format: String, on: Boolean): String =
    gatePlan(src, format, on).key

/** 真正切/转出像素。只在计划变化（换片幅/开关片边）时调一次。 */
private fun gateSource(src: Triple<FloatArray, Int, Int>, format: String, on: Boolean): GateSrc {
    val plan = gatePlan(src, format, on)
    if (plan.key.isEmpty()) return GateSrc(src.first, src.second, src.third, "", false)
    // 1) 先裁到门幅比例
    var bw = src.second
    var bh = src.third
    var buf = src.first
    val r = plan.rect
    if (r != null) {
        val (x0, y0, cw, ch) = intArrayOf(r[0], r[1], r[2], r[3])
        val out = FloatArray(cw * ch * 3)
        var dst = 0
        for (y in 0 until ch) {
            System.arraycopy(buf, ((y0 + y) * bw + x0) * 3, out, dst, cw * 3)
            dst += cw * 3
        }
        buf = out; bw = cw; bh = ch
    }
    // 2) 需要时顺时针转 90°：dst(x,y) = src(x=y, y=bh-1-x)，dst 尺寸 = bh × bw
    if (plan.rotate) {
        val out = FloatArray(bw * bh * 3)
        var i = 0
        for (x in 0 until bh) {
            val sy0 = bh - 1 - x
            for (y in 0 until bw) {
                val si = (sy0 * bw + y) * 3
                out[i] = buf[si]; out[i + 1] = buf[si + 1]; out[i + 2] = buf[si + 2]
                i += 3
            }
        }
        return GateSrc(out, bh, bw, plan.key, true)
    }
    return GateSrc(buf, bw, bh, plan.key, false)
}

/** 把引擎出的画布逆时针转回来（与 gateSource 的 +90° 正好互逆）。 */
private fun unrotate(b: Bitmap?): Bitmap? {
    if (b == null) return null
    return runCatching {
        Bitmap.createBitmap(b, 0, 0, b.width, b.height,
            android.graphics.Matrix().apply { postRotate(-90f) }, true)
    }.getOrElse { b }
}

// ---------------------------------------------------------------------------
// [v0.8.94] 片边上的字：边码（edge_text）与日期后背（date_imprint_*）
//
// 引擎只负责"印"，不负责"印什么"：`edge_text` 空串就什么都不印，日期同样要宿主把
// 文本排好传进来（RFC-031/032 的设计如此，开源端在 Session+FilmEdge.swift 里做）。
// 下面这张表逐条照搬开源端的 `Session.edgeText(for:gauge:)`：同一个胶片在 135 和
// 120 上印的字不一样（Gold 200 在 135 是 "KODAK GB 200-7"，在 120 是 "KODAK 200"），
// 因为那是实测片条上真实印的内容，不是营销名。
// ---------------------------------------------------------------------------
private val EDGE_TEXT_OWN: Map<String, Pair<String, String>> = mapOf( // (135, 120)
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
)

/** 当前胶片在给定片幅上的边码文字（与开源端同口径；表里没有的用显示名大写兜底）。 */
private fun edgeTextFor(stockId: String, overscanFormat: String): String {
    val gauge120 = overscanFormat.startsWith("120")
    EDGE_TEXT_OWN[stockId]?.let { return if (gauge120) it.second else it.first }
    // 表里没列的型号：用"厂牌 + 显示名"，与开源端用 profile 里的全名大写同一个结果
    // （Portra 400 → "KODAK PORTRA 400"，Ektar 100 → "KODAK EKTAR 100"）。
    // 增感是冲洗选择，不是另一种胶片，所以 "· Push 1 增感" 这类后缀不印。
    val label = ALL_VARIANTS.firstOrNull { it.id == stockId }?.label ?: return ""
    val name = label.substringBefore("·").substringBefore("(").trim()
    val maker = when {
        stockId.startsWith("kodak_") -> "KODAK "
        stockId.startsWith("fujifilm_") -> "FUJI "
        stockId.startsWith("ilford_") -> "ILFORD "
        else -> ""                       // CineStill 的显示名自带厂牌
    }
    val full = (maker + name).uppercase()
    return full.trim()
}

/** 日期默认值：开源端的日式顺序（'YY M D），当天日期。 */
private fun defaultDateText(): String {
    val c = java.util.Calendar.getInstance()
    val yy = c.get(java.util.Calendar.YEAR) % 100
    return "'%02d %d %d".format(yy, c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH))
}

/** 从照片 EXIF 的拍摄时间取日期（'YY M D）；取不到就用今天。 */
private fun exifDateText(ctx: Context, uri: Uri): String {
    runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            val ex = ExifInterface(ins)
            val s = ex.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: ex.getAttribute(ExifInterface.TAG_DATETIME)
            if (s != null && s.length >= 10) {
                val y = s.substring(0, 4).toIntOrNull()
                val mo = s.substring(5, 7).toIntOrNull()
                val d = s.substring(8, 10).toIntOrNull()
                if (y != null && mo != null && d != null) {
                    return "'%02d %d %d".format(((y % 100) + 100) % 100, mo, d)
                }
            }
        }
    }
    return defaultDateText()
}

/** 缩略图的粗平均色（诊断用：每 1/16 取一点），返回 "rrggbb"。 */
private fun avgColor(b: Bitmap): String {
    val step = maxOf(1, minOf(b.width, b.height) / 16)
    var r = 0L; var g = 0L; var bl = 0L; var n = 0
    var y = 0
    while (y < b.height) {
        var x = 0
        while (x < b.width) {
            val c = b.getPixel(x, y)
            r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; bl += c and 0xFF; n++
            x += step
        }
        y += step
    }
    if (n == 0) return "-"
    return "%02x%02x%02x".format((r / n).toInt(), (g / n).toInt(), (bl / n).toInt())
}

/** 把字符串安全地塞进 JSON（用户可以在边码/日期里输入引号、反斜杠）。 */
private fun jsonStr(s: String): String = buildString {
    append('"')
    for (c in s) when {
        c == '\\' -> append("\\\\")
        c == '"' -> append("\\\"")
        c == '\n' -> append("\\n")
        c == '\r' -> append("\\r")
        c == '\t' -> append("\\t")
        c < ' ' -> append("\\u%04x".format(c.code))
        else -> append(c)
    }
    append('"')
}

// 一个带左标签的分段胶囊行（片边枚举选择）
@Composable
fun OverscanSegRow(title: String, options: List<String>, current: String, onSelect: (String) -> Unit) {    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Color.White, fontSize = 13.sp)
        Spacer(Modifier.weight(1f))
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            options.forEach { o ->
                val active = current == o
                Text(if (o == "auto") "Auto" else o.replaceFirstChar { it.uppercase() },
                    color = if (active) Orange else Color.White, fontSize = 12.sp,
                    modifier = Modifier.padding(start = 6.dp).clip(RoundedCornerShape(9.dp))
                        .background(if (active) Ios.panelRaised else Color.Transparent)
                        .border(if (active) 1.dp else 0.dp, if (active) Orange else Color.Transparent, RoundedCornerShape(9.dp))
                        .clickable { onSelect(o) }.padding(horizontal = 10.dp, vertical = 6.dp))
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
