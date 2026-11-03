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
    var thumbSrc by remember { mutableStateOf<Triple<FloatArray, Int, Int>?>(null) } // 缩略图专用小尺寸源（长边~600），避免每次拿全尺寸 float 渲染
    var thumbCache by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    var session by remember { mutableLongStateOf(0L) }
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

    fun buildDelta(): String = buildString {
        append("{\"film_stock\":\"${filmVariant}\",\"print_stock\":\"${printVariant}\",")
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
        append("\"grain_active\":$grainOn,\"grain_amount\":$grainAmount,\"grain_sublayers_active\":$grainOn")
        // 片边（引擎真实 overscan）：开启时把格式/模式/seed/雾/漏光/片门/齿孔/载体交给引擎
        // forceNoOverscan 只由分级自救写入：卡死重试时临时按"无片边"下发，不改用户的开关状态。
        if (overscanActive && !forceNoOverscan) {
            append(",\"overscan_active\":true,\"overscan_format\":\"$overscanFormat\",\"overscan_mode\":\"$overscanMode\",")
            append("\"overscan_camera_seed\":$overscanCameraSeed,\"overscan_frame_seed\":$overscanFrameSeed,")
            append("\"overscan_fog\":$overscanFog,\"overscan_leaks\":$overscanLeaks,")
            append("\"overscan_gate\":\"$overscanGate\",\"overscan_holes\":\"$overscanHoles\",\"overscan_carrier\":\"$overscanCarrier\",")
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
            // 非片边：显式复位裁切，避免上次片边留下的 gate crop 残留（geometry_crop 是粘性的）
            append("\"geometry_crop_x\":0,\"geometry_crop_y\":0,\"geometry_crop_w\":1,\"geometry_crop_h\":1")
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
            // 数据行：仅当日期面额外带数据时空着（保持与开源同为一次曝光）
            append("\"date_imprint_data_text\":\"${jsonEsc(photoDataLine)}\"")
        }
        append("}")
    }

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
                setStep(1, false, true)
                stage.set("buildDelta")
                val delta = buildDelta()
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
                        val b = eng.renderToBitmap(sess, "live")
                        result = b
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
            Diagnostics.log("render", "[$reason] 渲染超时(${timeoutMs / 1000}s)，卡在 stage=${stage.get()}")
            // 换闸门：卡死线程仍握着旧锁，新渲染立刻可用（不换的话整机渲染就此报废）
            renderGate = java.util.concurrent.locks.ReentrantLock()
            renderWedged = true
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
    // 缩略图用 thumbSrc(小源) 渲染、关闭颗粒/光晕/卤化/眩光等细节层、preview_long_edge=800——只反映色调。
    fun renderThumbs(eng: SpektraEngine, ts: Triple<FloatArray, Int, Int>, filmId: String, printId: String,
                     ids: List<Variant>, section: Int, shouldCancel: () -> Boolean): Map<String, Bitmap> {
        val out = mutableMapOf<String, Bitmap>()
        val t0 = System.currentTimeMillis()
        Diagnostics.log("thumb", "渲染 ${ids.size} 张缩略图 (section=$section film=$filmId print=$printId)")
        // 与主渲染共用同一把（可替换的）闸门；抢不到就让位，绝不阻塞主渲染。
        // open/release 也必须在闸门里（r5）：它们和渲染共用引擎的 Vulkan 缓冲池。
        val gate = renderGate
        val locked = try {
            gate.tryLock(8, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: InterruptedException) { Thread.currentThread().interrupt(); false }
        if (!locked) { Diagnostics.log("thumb", "闸门被占用，跳过本次缩略图"); return out }
        var s = 0L
        try {
            s = eng.open(ts.first, ts.second, ts.third, 3, "{\"preview_long_edge\":800}")
            if (s == 0L) { Diagnostics.log("thumb", "open 失败 ${eng.lastError()}"); return out }
            for (v in ids) {
                // 主渲染优先：用户切胶片/相纸触发主渲染时，缩略图立即让位，避免饿死主渲染(25s超时)
                if (mainRenderPending) { Diagnostics.log("thumb", "让位主渲染，中断缩略图"); break }
                if (shouldCancel()) { Diagnostics.log("thumb", "取消渲染"); break }
                try {
                    // 胶片区：film_stock=各胶片, print_stock=当前相纸；相纸区：film_stock=当前胶片, print_stock=各相纸
                    val fs = if (section == 0) v.id else filmId
                    val ps = if (section == 0) printId else v.id
                    // 去碳层(CineStill)缩略图同样需 headroom_ev=0 跳过未移植的 spk_highlight_headroom kernel
                    val hs = if (fs.startsWith("cinestill_")) ",\"halation_headroom_ev\":0.0" else ""
                    // 相纸真实外观靠「表面光泽(glare)+纸基颗粒(grain)」体现：相纸区(8 张)保留这两层以真实显现各相纸差异；
                    // 胶片区(26 张)仍关细节层提速。卤化/定向成色是胶片侧，缩略图统一关闭。
                    val keepGlare = section == 1
                    val keepGrain = section == 1
                    eng.setParams(s, "{\"film_stock\":\"$fs\",\"print_stock\":\"$ps\"$hs,"
                        + "\"auto_exposure\":false,\"exposure_compensation_ev\":0.0,"
                        + "\"grain_active\":$keepGrain,\"halation_active\":false,\"dir_couplers_active\":false,\"glare_active\":$keepGlare}")
                    val b = eng.renderToBitmap(s, "preview")
                    if (b != null) out["$fs@$ps"] = b
                } catch (e: Exception) { Diagnostics.log("thumb", "${v.id} 失败: ${e.message}") }
            }
        } finally {
            // 释放也在闸门里：它把缓冲池的引用还给引擎，与渲染同一份内存账本
            if (s != 0L) runCatching { eng.sessionRelease(s) }
            gate.unlock()
        }
        Diagnostics.log("thumb", "缩略图完成 ${out.size} 张 ${System.currentTimeMillis() - t0}ms")
        return out
    }

    // 主渲染优先补渲：只渲当前组缺失的缩略图；主渲染进行时 renderThumbs 内部会让位
    fun renderMissingThumbs(eng: SpektraEngine, ts: Triple<FloatArray, Int, Int>, section: Int, filmId: String, printId: String) {
        val need = if (section == 1) PRINT_VARIANTS else FILM_VARIANTS
        val missing = need.filter {
            val k = if (section == 0) "${it.id}@$printId" else "$filmId@${it.id}"
            thumbCache[k] == null
        }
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
                    val b = doRender(e, s, "init")
                    preview = b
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
                    // 日期后背要的拍摄日与数据行：从 EXIF 取。读不到就让日期后背退回当天、
                    // 并且不印数据行 —— 和一台没设时间的相机一样，不编造数值。
                    runCatching { readExifShooting(ctx, pending) }.getOrNull()?.let { (d, line) ->
                        photoDate = d; photoDataLine = line
                        Diagnostics.log("import", "EXIF 拍摄日=${d?.joinToString("-") ?: "无"} 数据=\"$line\"")
                    }
                    // 生成缩略图专用小源（长边~600）：缩略图渲染用它，避免每次拿全尺寸 float open，显著降低内存与耗时
                    thumbSrc = downsampleFloat(decoded.first, decoded.second, decoded.third, 600)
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
    LaunchedEffect(section, thumbSrc, importBusy, filmVariant, printVariant) {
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
                // 卡死不再"打到死"：分级自救会逐级剥参数重试，直到能出图，
                // 并且把"哪一级开始能出图"写进日志（这就是二分定位）。
                val b = renderWithHeal(eng, session, "change")
                if (b != null) preview = b
                // 主渲染完成后补渲被让位中断的缩略图
                thumbSrc?.let { ts -> renderMissingThumbs(engine ?: eng, ts, section, filmVariant, printVariant) }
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
                            filmVariant = filmVariant, onFilmVariant = { filmVariant = it; renderTick++ },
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
                                status = "Deyva v0.8.89 · 移植自开源 spektrafilm 光谱物理引擎 · GPL-3.0"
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
                                    try {
                                        Diagnostics.log("export", "开始导出 fmt=${fmt.label} color=$color size=$sizeL q=$q dest=$saveDest")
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
    filmVariant: String, onFilmVariant: (String) -> Unit,
    printVariant: String, onPrintVariant: (String) -> Unit,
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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
        )
        // 品牌系列 chips（第三层分组）——胶囊式，字号加大、点按区加大，避免误触
        LazyRow(Modifier.padding(top = 6.dp), contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Box(Modifier.clip(RoundedCornerShape(18.dp))
                    .background(if (series == "全部") Orange else Ios.panel)
                    .clickable { series = "全部" }.padding(horizontal = 16.dp, vertical = 9.dp)) {
                    Text("全部", color = if (series == "全部") Color.White else Ios.label2, fontSize = 13.sp,
                         fontWeight = if (series == "全部") androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal)
                }
            }
            items(groups, key = { it.name }) { g ->
                Box(Modifier.clip(RoundedCornerShape(18.dp))
                    .background(if (series == g.name) Orange else Ios.panel)
                    .clickable { series = g.name }.padding(horizontal = 16.dp, vertical = 9.dp)) {
                    Text(g.name, color = if (series == g.name) Color.White else Ios.label2, fontSize = 13.sp,
                         fontWeight = if (series == g.name) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal)
                }
            }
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
                    // 关键：按 section 路由——胶片区点胶片(→film_stock)，相纸区点相纸(→print_stock)
                    val onClick = { if (section == 0) onFilmVariant(v.id) else onPrintVariant(v.id) }
                    // 选中态用弹簧动画：背景色、描边宽度、轻微放大（流体、可中断；reduceMotion 时降级）
                    val bg by animateColorAsState(if (sel) Ios.panelRaised else Ios.panel, fluidSpec(reduceMotion))
                    val borderW by animateDpAsState(if (sel) 1.5.dp else 0.dp, fluidSpec(reduceMotion))
                    val borderC by animateColorAsState(if (sel) Orange else Color.Transparent, fluidSpec(reduceMotion))
                    val cardScale by animateFloatAsState(if (sel) 1.06f else 1f, fluidSpec(reduceMotion))
                    Column(
                        Modifier.padding(3.dp).clip(RoundedCornerShape(12.dp)).graphicsLayer { scaleX = cardScale; scaleY = cardScale }
                            .background(bg)
                            .border(borderW, borderC, RoundedCornerShape(12.dp))
                            .clickable(onClick = onClick).padding(5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // key 与渲染一致：胶片区=「胶片@当前相纸」，相纸区=「当前胶片@相纸」，保证缩略图反映当前组合
                        Thumb(thumbCache, fallbackBmp, if (section == 0) "${v.id}@$printVariant" else "$filmVariant@${v.id}", 52)
                        Spacer(Modifier.height(3.dp))
                        Text(v.label, color = if (sel) Orange else Color.White, fontSize = 9.sp, maxLines = 1, textAlign = TextAlign.Center)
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
    onReseed: () -> Unit,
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
            // 边码文字：胶片厂印在片基上的那行字（KODAK GB 200-7 / FUJI S-400 / EASTMAN 5219…）
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("边码文字 Edge Print", color = Color.White, fontSize = 13.sp)
                    Text("厂商印在片基上的型号与帧号", color = Ios.label2, fontSize = 11.sp)
                }
                Spacer(Modifier.weight(1f))
                Switch(checked = overscanEdgeText, onCheckedChange = onOverscanEdgeText)
            }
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
                reduceMotion = reduceMotion, modifier = Modifier.padding(horizontal = 12.dp))
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("浓度 EV", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.weight(1f)); Text("%+.1f".format(dateBack.ev), color = Color.White, fontSize = 13.sp)
            }
            TickerSlider(value = dateBack.ev, onValueChange = { onDateBack(dateBack.copy(ev = it)) },
                onValueChangeFinished = onDateBackCommit, valueRange = -2f..8f, snapStep = 0.5f, majorStep = 2f,
                reduceMotion = reduceMotion, modifier = Modifier.padding(horizontal = 12.dp))
        }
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
private fun jsonEsc(s: String): String =
    s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ")

// 一位小数、去掉末尾的 .0：1.8 / 2 / 11（与开源 trimmed() 一致）
private fun trimNum(v: Double): String {
    val s = "%.1f".format(v)
    return if (s.endsWith(".0")) s.dropLast(2) else s
}

// 读照片的拍摄日与拍摄数据（RFC-031/033）。RAW 与栅格都由 ExifInterface 覆盖；
// 读不到就返回 null/空，界面会退回当天日期、并且不印数据行。
private fun readExifShooting(ctx: Context, uri: Uri): Pair<IntArray?, String> {
    var day: IntArray? = null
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
