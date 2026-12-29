package com.spektra.android

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.core.content.FileProvider
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.Crossfade
import androidx.compose.animation.togetherWith
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.core.Animatable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import androidx.compose.ui.geometry.Size
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import androidx.compose.runtime.snapshotFlow
import com.hinnka.mycamera.ml.DepthEstimator
import com.hinnka.mycamera.processor.DepthBokehProcessor
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

// 全局渲染互斥锁：主预览渲染与缩略图渲染共享同一 Vulkan GPU，
// 必须串行执行，否则并发 setParams/renderToBitmap 会互相抢占导致 10 倍降速
//
// [v0.8.93-r3] 用**可替换**的 ReentrantLock，而不是 `synchronized(obj)`。
// 原因：原生调用一旦卡死（Vulkan 挂起），那个线程会**永久**持有 Java monitor，
// 之后每一次渲染都排在它后面等，界面就只剩一个转圈 —— 这就是用户说的
// "必须退出软件重进"。换成可替换的锁之后，超时可以换一把新锁并重建引擎，
// 卡死的那根线程只会烂在它自己那把旧锁上，不再连累后续渲染。
@Volatile internal var renderGate = java.util.concurrent.locks.ReentrantLock()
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
internal fun <T> withEngineGate(timeoutMs: Long, what: String, block: () -> T): T? {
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

data class Variant(val id: String, val label: String)
data class StockGroup(val name: String, val variants: List<Variant>)

// 第二层=品牌/系列，第三层=具体型号。数据全部来自开源 profiles/engine/resources/profiles/*.json（131 个文件）。
val FILM_GROUPS = listOf(
    StockGroup("Kodak 彩色负片", listOf(
        Variant("kodak_portra_400", "Portra 400"),
        Variant("kodak_portra_800", "Portra 800"),
        Variant("kodak_portra_800_push1", "Portra 800 · Push 1 增感"),
        Variant("kodak_portra_800_push2", "Portra 800 · Push 2 增感"),
        Variant("kodak_portra_160", "Portra 160"),
        Variant("kodak_portra_160nc", "Portra 160NC · 自然色"),
        Variant("kodak_portra_160vc", "Portra 160VC · 鲜艳"),
        Variant("kodak_portra_400nc", "Portra 400NC · 自然色"),
        Variant("kodak_portra_400vc", "Portra 400VC · 鲜艳"),
        Variant("kodak_gold_200", "Gold 200"),
        Variant("kodak_ektar_100", "Ektar 100"),
        Variant("kodak_ultramax_400", "Ultramax 400"),
        Variant("kodak_verita_200d", "Verita 200D"),
        Variant("kodak_ektapress_pj100", "Ektapress PJ100"),
        Variant("kodak_portra_100t", "Portra 100T"),
        Variant("kodak_pro_100", "Pro 100"),
        Variant("kodak_pro_image_100", "Pro Image 100"),
        Variant("kodak_profoto_100", "Profoto 100"),
        Variant("kodak_royal_gold_100", "Royal Gold 100"),
        Variant("kodak_ultra_color_100uc", "Ultra Color 100UC"),
        Variant("kodak_high_definition_200", "High Definition 200"),
        Variant("kodak_royal_gold_200", "Royal Gold 200"),
        Variant("kodak_royal_supra_200", "Royal Supra 200"),
        Variant("kodak_supra_200", "Supra 200"),
        Variant("kodak_high_definition_400", "High Definition 400"),
        Variant("kodak_pro_400mc", "Pro 400 MC"),
        Variant("kodak_royal_gold_400", "Royal Gold 400"),
        Variant("kodak_royal_supra_400", "Royal Supra 400"),
        Variant("kodak_supra_400", "Supra 400"),
        Variant("kodak_ultra_color_400uc", "Ultra Color 400UC"),
        Variant("kodak_ektapress_pj800", "Ektapress PJ800"),
        Variant("kodak_vericolor_iii", "Vericolor III"),
    )),
    StockGroup("Kodak 反转片", listOf(
        Variant("kodak_ektachrome_100", "Ektachrome 100"),
        Variant("kodak_kodachrome_64", "Kodachrome 64"),
        Variant("kodak_kodachrome_25", "Kodachrome 25"),
        Variant("kodak_ektachrome_64", "Ektachrome 64"),
        Variant("kodak_ektachrome_64t", "Ektachrome 64T"),
        Variant("kodak_ektachrome_100_plus", "Ektachrome 100 Plus"),
        Variant("kodak_ektachrome_100d_7294", "Ektachrome 100D 7294"),
        Variant("kodak_ektachrome_e100_2", "Ektachrome E100 (E-4000)"),
        Variant("kodak_ektachrome_e100g", "Ektachrome E100G"),
        Variant("kodak_ektachrome_e100vs", "Ektachrome E100VS"),
        Variant("kodak_elite_chrome_extra_color_100", "Elite Chrome Extra Color 100"),
        Variant("kodak_ektachrome_160t", "Ektachrome 160T"),
        Variant("kodak_ektachrome_e200", "Ektachrome E200"),
        Variant("kodak_elite_chrome_200", "Elite Chrome 200"),
        Variant("kodak_kodachrome_200", "Kodachrome 200"),
        Variant("kodak_ektachrome_320t", "Ektachrome 320T"),
        Variant("kodak_ektachrome_400x", "Ektachrome 400X"),
        Variant("kodak_elite_chrome_400", "Elite Chrome 400"),
        Variant("kodak_ektachrome_p1600", "Ektachrome P1600"),
    )),
    StockGroup("Kodak 电影卷", listOf(
        Variant("kodak_vision3_50d", "Vision3 50D"),
        Variant("kodak_vision3_200t", "Vision3 200T"),
        Variant("kodak_vision3_250d", "Vision3 250D"),
        Variant("kodak_vision3_500t", "Vision3 500T"),
        Variant("kodak_vision2_50d", "Vision2 50D"),
        Variant("kodak_vision2_100t", "Vision2 100T"),
        Variant("kodak_vision_200t", "Vision 200T"),
        Variant("kodak_vision2_200t", "Vision2 200T"),
        Variant("kodak_vision_250d", "Vision 250D"),
        Variant("kodak_vision2_250d", "Vision2 250D"),
        Variant("kodak_vision_320t", "Vision 320T"),
        Variant("kodak_vision_500t", "Vision 500T"),
        Variant("kodak_vision_500t_5263", "Vision 500T (5263)"),
        Variant("kodak_vision2_500t", "Vision2 500T"),
        Variant("kodak_vision2_expression_500t", "Vision2 Expression 500T"),
        Variant("kodak_vision_800t", "Vision 800T"),
    )),
    StockGroup("Fujifilm 彩色负片", listOf(
        Variant("fujifilm_pro_400h", "Pro 400H"),
        Variant("fujifilm_xtra_400", "X-Tra 400"),
        Variant("fujifilm_c200", "C200"),
        Variant("fujifilm_superia_100", "Superia 100"),
        Variant("fujifilm_npl_160", "NPL 160"),
        Variant("fujifilm_pro_160c", "Pro 160C"),
        Variant("fujifilm_pro_160s", "Pro 160S"),
        Variant("fujifilm_200", "200"),
        Variant("fujifilm_nexia_a200", "Nexia A200"),
        Variant("fujifilm_superia_200", "Superia 200"),
        Variant("fujifilm_400", "400"),
        Variant("fujifilm_nexia_400", "Nexia 400"),
        Variant("fujifilm_true_definition_400", "True Definition 400"),
        Variant("fujifilm_nexia_800", "Nexia 800"),
        Variant("fujifilm_pro_800z", "Pro 800Z"),
        Variant("fujifilm_superia_xtra_800", "Superia X-TRA 800"),
        Variant("fujifilm_superia_1600", "Superia 1600"),
        Variant("fujifilm_superia_reala", "Superia Reala"),
    )),
    StockGroup("Fujifilm 反转片", listOf(
        Variant("fujifilm_velvia_100", "Velvia 100"),
        Variant("fujifilm_provia_100f", "Provia 100F"),
        Variant("fujifilm_velvia_50", "Velvia 50"),
        Variant("fujifilm_64t_type_ii", "64T Type II"),
        Variant("fujifilm_astia_100f", "Astia 100F"),
        Variant("fujifilm_sensia_100", "Sensia 100"),
        Variant("fujifilm_velvia_100f", "Velvia 100F"),
        Variant("fujifilm_sensia_200", "Sensia 200"),
        Variant("fujifilm_provia_400f", "Provia 400F"),
        Variant("fujifilm_sensia_400", "Sensia 400"),
    )),
    StockGroup("Fujifilm 电影卷", listOf(
        Variant("fujifilm_f_64d", "F-64D"),
        Variant("fujifilm_eterna_vivid_160", "Eterna Vivid 160"),
        Variant("fujifilm_eterna_250", "Eterna 250"),
        Variant("fujifilm_eterna_250d", "Eterna 250D"),
        Variant("fujifilm_eterna_400", "Eterna 400"),
        Variant("fujifilm_eterna_500", "Eterna 500"),
        Variant("fujifilm_reala_500d", "Reala 500D"),
    )),
    StockGroup("CineStill 去碳层", listOf(
        Variant("cinestill_50d", "CineStill 50D"),
        Variant("cinestill_800t", "CineStill 800T"),
    )),
    StockGroup("黑白银盐胶片", listOf(
        Variant("ilford_hp5_plus_400", "HP5 Plus 400"),
        Variant("fujifilm_neopan_acros_100_ii", "Neopan Acros 100 II"),
        Variant("kodak_tmax_100", "T-Max 100"),
        Variant("kodak_tri_x_400", "Tri-X 400"),
        Variant("ilford_pan_f_plus_50", "Pan F Plus 50"),
        Variant("ilford_ortho_plus_80", "Ortho Plus 80"),
        Variant("ilford_delta_100", "Delta 100"),
        Variant("ilford_fp4_plus_125", "FP4 Plus 125"),
        Variant("kodak_plus_x_125", "Plus-X 125"),
        Variant("ilford_sfx_200", "SFX 200"),
        Variant("ilford_delta_400", "Delta 400"),
        Variant("fujifilm_neopan_400", "Neopan 400 Pro"),
        Variant("kodak_tmax_400", "T-Max 400"),
        Variant("ilford_xp2_super_400", "XP2 Super 400"),
        Variant("fujifilm_neopan_1600", "Neopan 1600 Pro"),
        Variant("ilford_delta_3200", "Delta 3200"),
        Variant("kodak_tmax_p3200", "T-Max P3200"),
        Variant("kodak_double_x_5222", "Double-X 5222"),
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

// ───────────────────────────── 黑白：乳剂 ↔ 相纸 ↔ 号数 ─────────────────────────────

/**
 * 黑白乳剂。这四支的 `info.channel_model` 是 `bw`，走的是引擎的单通道管线。
 *
 * 光看名字看不出来，但黑白片和彩色相纸**根本配不上**：单通道的负片密度送进彩色
 * 相纸的三层乳剂，出来的是一张偏青的怪画。所以选片的时候得把相纸一起带着走。
 */
private val BW_FILMS = setOf(
    "fujifilm_neopan_1600", "fujifilm_neopan_400", "fujifilm_neopan_acros_100_ii",
    "ilford_delta_100", "ilford_delta_3200", "ilford_delta_400", "ilford_fp4_plus_125",
    "ilford_hp5_plus_400", "ilford_ortho_plus_80", "ilford_pan_f_plus_50", "ilford_sfx_200",
    "ilford_xp2_super_400", "kodak_double_x_5222", "kodak_plus_x_125", "kodak_tmax_100",
    "kodak_tmax_400", "kodak_tmax_p3200", "kodak_tri_x_400"
)
const val BW_PAPER = "ilford_multigrade_iv_rc"

fun isBwFilm(id: String): Boolean = id in BW_FILMS
fun isBwPaper(id: String): Boolean = id == BW_PAPER

/** 每支片的 `info.target_print`：上游给这支乳剂配的相纸。 */
internal val TARGET_PRINT = mapOf(
    "fujifilm_c200" to "fujifilm_crystal_archive_typeii",
    "fujifilm_pro_400h" to "fujifilm_crystal_archive_typeii",
    "fujifilm_xtra_400" to "fujifilm_crystal_archive_typeii",
    "fujifilm_neopan_acros_100_ii" to BW_PAPER,
    "ilford_hp5_plus_400" to BW_PAPER,
    "kodak_tmax_100" to BW_PAPER,
    "kodak_tri_x_400" to BW_PAPER,
    "kodak_ektar_100" to "kodak_portra_endura",
    "kodak_gold_200" to "kodak_portra_endura",
    "kodak_portra_160" to "kodak_portra_endura",
    "kodak_portra_160nc" to "kodak_portra_endura",
    "kodak_portra_160vc" to "kodak_portra_endura",
    "kodak_portra_400" to "kodak_portra_endura",
    "kodak_portra_400nc" to "kodak_portra_endura",
    "kodak_portra_400vc" to "kodak_portra_endura",
    "kodak_portra_800" to "kodak_portra_endura",
    "kodak_portra_800_push1" to "kodak_portra_endura",
    "kodak_portra_800_push2" to "kodak_portra_endura",
    "kodak_ultramax_400" to "kodak_portra_endura",
    "kodak_verita_200d" to "kodak_2383",
    "kodak_vision3_50d" to "kodak_2383",
    "kodak_vision3_200t" to "kodak_2383",
    "kodak_vision3_250d" to "kodak_2383",
    "kodak_vision3_500t" to "kodak_2383",
    "fujifilm_200" to "fujifilm_crystal_archive_typeii",
    "fujifilm_400" to "fujifilm_crystal_archive_typeii",
    "fujifilm_64t_type_ii" to "kodak_portra_endura",
    "fujifilm_astia_100f" to "kodak_portra_endura",
    "fujifilm_eterna_250" to "kodak_2383",
    "fujifilm_eterna_250d" to "kodak_2383",
    "fujifilm_eterna_400" to "kodak_2383",
    "fujifilm_eterna_500" to "kodak_2383",
    "fujifilm_eterna_vivid_160" to "kodak_2383",
    "fujifilm_f_64d" to "kodak_2383",
    "fujifilm_neopan_1600" to "ilford_multigrade_iv_rc",
    "fujifilm_neopan_400" to "ilford_multigrade_iv_rc",
    "fujifilm_nexia_400" to "fujifilm_crystal_archive_typeii",
    "fujifilm_nexia_800" to "fujifilm_crystal_archive_typeii",
    "fujifilm_nexia_a200" to "fujifilm_crystal_archive_typeii",
    "fujifilm_npl_160" to "fujifilm_crystal_archive_typeii",
    "fujifilm_pro_160c" to "fujifilm_crystal_archive_typeii",
    "fujifilm_pro_160s" to "fujifilm_crystal_archive_typeii",
    "fujifilm_pro_800z" to "fujifilm_crystal_archive_typeii",
    "fujifilm_provia_400f" to "kodak_portra_endura",
    "fujifilm_reala_500d" to "kodak_2383",
    "fujifilm_sensia_100" to "kodak_portra_endura",
    "fujifilm_sensia_200" to "kodak_portra_endura",
    "fujifilm_sensia_400" to "kodak_portra_endura",
    "fujifilm_superia_100" to "fujifilm_crystal_archive_typeii",
    "fujifilm_superia_1600" to "fujifilm_crystal_archive_typeii",
    "fujifilm_superia_200" to "fujifilm_crystal_archive_typeii",
    "fujifilm_superia_reala" to "fujifilm_crystal_archive_typeii",
    "fujifilm_superia_xtra_800" to "fujifilm_crystal_archive_typeii",
    "fujifilm_true_definition_400" to "fujifilm_crystal_archive_typeii",
    "fujifilm_velvia_100f" to "kodak_portra_endura",
    "fujifilm_velvia_50" to "kodak_portra_endura",
    "ilford_delta_100" to "ilford_multigrade_iv_rc",
    "ilford_delta_3200" to "ilford_multigrade_iv_rc",
    "ilford_delta_400" to "ilford_multigrade_iv_rc",
    "ilford_fp4_plus_125" to "ilford_multigrade_iv_rc",
    "ilford_ortho_plus_80" to "ilford_multigrade_iv_rc",
    "ilford_pan_f_plus_50" to "ilford_multigrade_iv_rc",
    "ilford_sfx_200" to "ilford_multigrade_iv_rc",
    "ilford_xp2_super_400" to "ilford_multigrade_iv_rc",
    "kodak_double_x_5222" to "ilford_multigrade_iv_rc",
    "kodak_ektachrome_100_plus" to "kodak_portra_endura",
    "kodak_ektachrome_100d_7294" to "kodak_portra_endura",
    "kodak_ektachrome_160t" to "kodak_portra_endura",
    "kodak_ektachrome_320t" to "kodak_portra_endura",
    "kodak_ektachrome_400x" to "kodak_portra_endura",
    "kodak_ektachrome_64" to "kodak_portra_endura",
    "kodak_ektachrome_64t" to "kodak_portra_endura",
    "kodak_ektachrome_e100_2" to "kodak_portra_endura",
    "kodak_ektachrome_e100g" to "kodak_portra_endura",
    "kodak_ektachrome_e100vs" to "kodak_portra_endura",
    "kodak_ektachrome_e200" to "kodak_portra_endura",
    "kodak_ektachrome_p1600" to "kodak_portra_endura",
    "kodak_ektapress_pj100" to "kodak_portra_endura",
    "kodak_ektapress_pj800" to "kodak_portra_endura",
    "kodak_elite_chrome_200" to "kodak_portra_endura",
    "kodak_elite_chrome_400" to "kodak_portra_endura",
    "kodak_elite_chrome_extra_color_100" to "kodak_portra_endura",
    "kodak_high_definition_200" to "kodak_portra_endura",
    "kodak_high_definition_400" to "kodak_portra_endura",
    "kodak_kodachrome_200" to "kodak_portra_endura",
    "kodak_kodachrome_25" to "kodak_portra_endura",
    "kodak_plus_x_125" to "ilford_multigrade_iv_rc",
    "kodak_portra_100t" to "kodak_portra_endura",
    "kodak_pro_100" to "kodak_portra_endura",
    "kodak_pro_400mc" to "kodak_portra_endura",
    "kodak_pro_image_100" to "kodak_portra_endura",
    "kodak_profoto_100" to "kodak_portra_endura",
    "kodak_royal_gold_100" to "kodak_portra_endura",
    "kodak_royal_gold_200" to "kodak_portra_endura",
    "kodak_royal_gold_400" to "kodak_portra_endura",
    "kodak_royal_supra_200" to "kodak_portra_endura",
    "kodak_royal_supra_400" to "kodak_portra_endura",
    "kodak_supra_200" to "kodak_portra_endura",
    "kodak_supra_400" to "kodak_portra_endura",
    "kodak_tmax_400" to "ilford_multigrade_iv_rc",
    "kodak_tmax_p3200" to "ilford_multigrade_iv_rc",
    "kodak_ultra_color_100uc" to "kodak_portra_endura",
    "kodak_ultra_color_400uc" to "kodak_portra_endura",
    "kodak_vericolor_iii" to "kodak_portra_endura",
    "kodak_vision2_100t" to "kodak_2383",
    "kodak_vision2_200t" to "kodak_2383",
    "kodak_vision2_250d" to "kodak_2383",
    "kodak_vision2_500t" to "kodak_2383",
    "kodak_vision2_50d" to "kodak_2383",
    "kodak_vision2_expression_500t" to "kodak_2383",
    "kodak_vision_200t" to "kodak_2383",
    "kodak_vision_250d" to "kodak_2383",
    "kodak_vision_320t" to "kodak_2383",
    "kodak_vision_500t" to "kodak_2383",
    "kodak_vision_500t_5263" to "kodak_2383",
    "kodak_vision_800t" to "kodak_2383",
)
/**
 * 换胶片时把相纸一起换过去。
 *
 * 只在"通道模型对不上"时才动手：黑白片配彩色纸、或彩色片配黑白纸。其它情况一律
 * 不动 —— 用户挑了 Ektar 却想印在 Supra 上，那是他的自由，不该被自动改掉。
 */
fun paperForFilm(filmId: String, current: String): String {
    if (isBwFilm(filmId) == isBwPaper(current)) return current
    return if (isBwFilm(filmId)) BW_PAPER
           else TARGET_PRINT[filmId] ?: defaultPrintForFilm(filmId)
}

/**
 * r153.3：按片种给默认相纸。反转片（E-6）不是负片，必须印在正片相纸
 * （Vision 2383）上 —— 拿负片纸去烘它的 LUT 会退化成原色（黑端撞顶）。
 * TARGET_PRINT 里没列这些反转片，所以在这里兜底。
 */
/** r171：正片（E-6 / K-14）—— 这类胶片没有相纸层，可直扫跳过相纸。 */
fun isPositiveFilm(filmId: String): Boolean =
    filmId.startsWith("fujifilm_velvia") || filmId.startsWith("fujifilm_provia") ||
    filmId.startsWith("kodak_ektachrome") || filmId.startsWith("kodak_kodachrome") ||
    filmId.startsWith("fujifilm_astia") || filmId.startsWith("fujifilm_sensia")

fun defaultPrintForFilm(filmId: String): String = when {
    filmId.startsWith("fujifilm_velvia") || filmId.startsWith("fujifilm_provia") ||
    filmId.startsWith("kodak_ektachrome") || filmId.startsWith("kodak_kodachrome") -> "kodak_2383"
    isBwFilm(filmId) -> BW_PAPER
    else -> TARGET_PRINT[filmId] ?: "kodak_portra_endura"
}

/**
 * Multigrade 的号数表。
 *
 * 数据来自 SpektraLab 的 `engine/resources_product/paper_grades.json`：每一号给出
 * 一组 m/y 中性滤片和一个印相曝光量，让中灰在换号之后仍然钉在同一个位置 ——
 * 真实暗房里这就是"换号之后重新配光"的那一步，少做这一步，反差一变亮度也跟着变。
 *
 * 表是在 Tri-X 上拟合的，但因为补偿量是**相纸自己的**、曝光按胶片的中间密度定，
 * 所以同一张表印 T-Max / Acros / HP5 也对（上游 `bw_checks.py` 验过）。
 */
data class BwGrade(val id: String, val magenta: Float, val yellow: Float, val exposure: Float)

val MULTIGRADE: Map<String, BwGrade> = linkedMapOf(
    "00" to BwGrade("00", 0f, 199.0f, 0.5323f),
    "0" to BwGrade("0", 0f, 137.9f, 0.6642f),
    "1" to BwGrade("1", 0f, 99.8f, 0.8257f),
    "2" to BwGrade("2", 0f, 68.0f, 1.0f),
    "3" to BwGrade("3", 0f, 34.1f, 1.159f),
    "4" to BwGrade("4", 39.1f, 0f, 1.334f),
    "5" to BwGrade("5", 151.7f, 0f, 1.3507f),
)
/** 2 号是 Multigrade 的标准反差，也是这套表的基准点（exposure = 1）。 */
const val BW_GRADE_DEFAULT = "2"


val FORMATS = listOf("110 13×17", "APS 16.7×22", "135 24×32", "120 56×75")
val FORMAT_MM = listOf(17f, 22f, 32f, 75f)

// 常见 RAW 扩展名：命中则走引擎 LibRaw 解码，否则走 BitmapFactory 栅格解码
private val RAW_EXTS = listOf("dng", "cr2", "cr3", "nef", "arw", "raf", "orf", "rw2", "pef", "srf", "x3f", "iiq", "3fr", "fff", "mef", "mos")
// 「导入文件」放行的普通位图扩展名（SAF 给的是任意文件，得自己挡一道）
private val RASTER_EXTS = listOf("jpg", "jpeg", "png", "heic", "heif", "tif", "tiff", "webp", "bmp")

/**
 * 深度虚化并发闸门：导出 / 批量冲洗期间挂起后台预览虚化。
 * DA-V2 是 99 MB CPU 推理 + 每次新建 EGL 上下文的离屏 PSF，和 Vulkan 全尺寸渲染
 * 同时跑会把 Adreno 的显存/上下文打爆，表现为导出时 `VkResult -4`（设备丢失）。
 * 导出线程自己调用的 [applyPhotoDepthBokeh] 不受此闸门限制。
 */
object DepthBokehGuard {
    @Volatile
    var busy = false
}

/** 照片编辑链路的深度虚化：MiDaS / Depth Anything V2 均内置随包，预览与导出共用同一套参数。 */
private fun applyPhotoDepthBokeh(ctx: Context, b: Bitmap, st: OssState): Bitmap {
    if (!st.depthBokeh) return b
    return runBlocking(Dispatchers.IO) {
        runCatching {
            DepthBokehProcessor.warmup(ctx.applicationContext)
            DepthBokehProcessor.forPhotos(ctx).applyHighQualityBokeh(
                null, b, st.depthFocusX, st.depthFocusY, st.depthAperture
            )
        }.getOrElse { t ->
            Diagnostics.log("oss", "深度虚化失败：${t.message}")
            b
        }
    }
}

/** 漏光骰子前的状态，供「相机自带」一键还原（r171.9.102）。 */
private data class LeakShuffleBackup(
    val frameSeed: Int,
    val leakKind: String,
    val leaks: Float,
    val rebateFrameSeed: Float,
    val rebateLeaks: Float,
)

class MainActivity : ComponentActivity() {

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP ||
            keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN
        ) {
            if (CameraKeys.onVolume?.invoke(keyCode) == true) return true
        }
        return super.onKeyDown(keyCode, event)
    }
    private val pendingImport = mutableStateOf<Uri?>(null)
    // [r48] 从系统分享面板进来的图。先落在缓存里，等引擎就绪再交给导入流程 ——
    // 冷启动时分享过来的图比引擎初始化快，直接塞进 pendingImport 会撞上"引擎未就绪"。
    private val pendingShare = mutableStateOf<Uri?>(null)
    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        pendingImport.value = uri
    }

    /**
     * [r40] 「导入文件」：绕开系统相册直接读原始文件。
     *
     * 相册（Photo Picker）在不少 ROM 上会过滤掉 RAW，或者只给一个转码后的
     * JPEG 预览 —— 用户看到的就是「相机拍的 ARW 根本不在列表里」。SAF 的
     * OpenDocument 拿的是文件本身的 content Uri，没有这层过滤。
     */
    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val name = rawDisplayName(this, uri)
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in RAW_EXTS || ext in RASTER_EXTS) {
            pendingImport.value = uri
        } else {
            android.widget.Toast.makeText(
                this, "不支持的文件类型：${name.ifBlank { "未命名" }}", android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 整个进程统一走 edge-to-edge：内容铺到系统栏下面，谁需要让位谁自己按 insets 让
        // （主界面是 Scaffold 的 contentWindowInsets，观片台是自己 systemBarsPadding）。
        //
        // r47 之前这里不设，全靠系统默认的 fit 模式，而观片台为了铺满整屏会临时切到
        // edge-to-edge、退出时再切回来。问题就出在这次"切回来"：窗口模式变了，但
        // 已经派发下去的 insets 不会立刻重算，Scaffold 于是又按状态栏高度让了一次位 ——
        // 顶栏就从原来的位置往下掉了一截，要等下次转屏或重启才恢复。
        // 现在窗口模式从启动到退出都不再变，观片台只显隐系统栏，不可能再牵连顶栏。
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        // [r121] 界面翻成米白之后，状态栏/导航栏必须跟着翻。
        //
        // 两个坑，都是真机上才看得见的：
        //  1. `getInsetsController` 在 onCreate 里**可能拿到 null**（decorView 还没
        //     attach 到 ViewRootImpl），包在 runCatching 里就静默失效 —— 表现是
        //     状态栏图标一整条白的，配米白底完全看不见。
        //  2. 主题里的 `android:statusBarColor` 在部分 OEM 上会被忽略，状态栏
        //     自己按深色画一条黑带。所以除了 style 里写，这里再强制设一次色。
        //
        // 两件事都挪到 decorView attach 之后做（post），并保持幂等 —— 相机和灯箱
        // 在各自退出时会把图标改回深色。
        window.decorView.post {
            runCatching {
                // 老 API 的两个 flag 仍然要设：没有 FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
                // 时，`statusBarColor` 会被系统忽略（它在 Lollipop 上就是配这个 flag
                // 用的）。小米这类 ROM 对"没声明要画系统栏背景"的 app 会直接灌一条
                // 黑色 —— 米白界面上就是顶上一条黑带。
                window.addFlags(
                    android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
                )
                window.clearFlags(
                    android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                )
                @Suppress("DEPRECATION")
                window.statusBarColor = SysBar.light
                @Suppress("DEPRECATION")
                window.navigationBarColor = SysBar.light
                androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                    ?.apply {
                        isAppearanceLightStatusBars = true
                        isAppearanceLightNavigationBars = true
                    }
            }
        }
        // 挖孔模式也一次定死：默认的 DEFAULT 会让竖屏顶部整条为前摄让位（状态栏收起来
        // 了那条黑还在），观片台铺满整屏时就露馅。这个属性同样不能在进出观片台时来回切。
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        Diagnostics.init(applicationContext) // 持久化诊断日志：崩溃后保留上次会话日志
        DvTheme.init(applicationContext)      // 明/夜主题：读取上次选择
        EngineChoice.init(applicationContext) // [r171.9.28] 冲洗引擎：读取上次选择
        FotufilmCatalog.init(applicationContext) // [r171.9.32] 47 支胶片清单（catalog.txt）
        // [r171.9.37] 参数自测：am start ... --ez fotutest true，结果看 logcat 的 fotutest 行。
        if (intent?.hasExtra("fotutest") == true) {
            Thread { kotlinx.coroutines.runBlocking { FotufilmSelfTest.run(applicationContext) } }.start()
        }
        // [r171.9.40] 只跑本轮新增项的快测（完整自测约 10 分钟，定位问题太慢）
        if (intent?.hasExtra("fotufocus") == true) {
            Thread { kotlinx.coroutines.runBlocking { FotufilmSelfTest.runFocus(applicationContext) } }.start()
        }
        if (intent?.hasExtra("fotuframe") == true) {
            Thread { kotlinx.coroutines.runBlocking { FotufilmSelfTest.runFrames(applicationContext) } }.start()
        }
        if (intent?.hasExtra("fotunew") == true) {
            Thread { kotlinx.coroutines.runBlocking { FotufilmSelfTest.runNew(applicationContext) } }.start()
        }
        // [r171.9.57] 只跑柔光镜 / 乳剂层扩散（约 1 分钟）
        if (intent?.hasExtra("fotuce") == true) {
            Thread { kotlinx.coroutines.runBlocking { FotufilmSelfTest.runCe(applicationContext) } }.start()
        }
        setContent {
            // [r171.9.8] 主界面系统栏跟随明/夜主题（原来从没设过，永远是黑色，
            // 明亮主题下顶部那条黑栏和米白界面接不上）。
            DvSysBars(statusDark = DvTheme.night.value)
            // [r104] 整个 App 从来没有包过 MaterialTheme —— 于是所有 Material3 组件
            // （AlertDialog 的标题/正文色、TextButton 的文字色、CircularProgressIndicator、
            // 输入框光标）走的都是**库自带的那套默认值**：紫色 primary、中性 surface。
            // 各调用点只能一个个手写 `containerColor = Dv.panelRaised` 去打补丁，补不到
            // 的（按钮文字、进度圈）就一直留着一层"系统设置页"的色。
            //
            // 这里把暗房色板整套灌进去，M3 组件就落到自己的语汇里。已经显式写了颜色的
            // 调用点不受影响（显式参数优先），只有那些"没写所以用了默认"的地方会变 ——
            // 那正是要修的。
            MaterialTheme(
                // [r121] dark → light。翻亮之后若仍用 darkColorScheme，
                // 所有"没显式写颜色"的 M3 组件（进度圈、输入框、对话框标题）
                // 都会拿浅色的默认前景画在米白底上 —— 直接消失。
                colorScheme = lightColorScheme(
                    primary = Dv.accent,
                    onPrimary = Dv.paper,
                    primaryContainer = Dv.accentDim,
                    onPrimaryContainer = Dv.accent,
                    secondary = Dv.orangeLight,
                    onSecondary = Dv.paper,
                    background = Dv.root,
                    onBackground = Dv.label1,
                    surface = Dv.panel,
                    onSurface = Dv.label1,
                    surfaceVariant = Dv.panelRaised,
                    onSurfaceVariant = Dv.label2,
                    outline = Dv.separator,
                    outlineVariant = Dv.separator,
                    error = Dv.red,
                    onError = Dv.paper,
                    scrim = Color.Black,
                ),
            ) {
                // [r171.9.98] 开源字体总开关：Glow Sans SC Condensed 作为中文正文，
                // Barlow Semi Condensed 接管数字读数；关闭时维持系统字体。
                ProvideTextStyle(TextStyle(fontFamily = Dv.sans)) {
                SpektraScreen(
                    onPickPhoto = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    onPickFile = { filePicker.launch(arrayOf("*/*")) },
                    pendingImport = pendingImport,
                    pendingShare = pendingShare,
                )
                }
            }
        }
        // 只在"真正新开"时处理分享：转屏/进程恢复时 onCreate 会再跑一遍，
        // 同一个 Intent 会再把那张图导一次。
        if (savedInstanceState == null) handleSharedIntent(intent)
    }

    /**
     * [r48] 系统分享面板把图交给我们（ACTION_SEND / SEND_MULTIPLE）。
     *
     * 两条硬性处理：
     *  1. **立刻复制到自己的缓存**。分享进来的 `content://` 只是对方临时授给我们的读
     *     权限，绑定在"这一份 Intent 的接收方"上；而这张图之后还要被 RAW 解码、读
     *     EXIF、导出时再读一遍。复制一份之后整条链路只认自己的文件，不会有"刚导入
     *     好好的，导出时说没权限"。
     *  2. 复制放在后台线程，完成后才置 pendingShare —— 大图 copy 几百毫秒，不能卡主线程。
     */
    private fun handleSharedIntent(intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return
        // 不要按 action 去猜 EXTRA_STREAM 的静态类型：SEND 里塞 ArrayList、SEND_MULTIPLE
        // 里塞单个 Uri 的 app 都真实存在。拿 Any? 再判，谁都不会崩。
        val raw = intent.extras?.get(Intent.EXTRA_STREAM)
        val list: List<Uri> = when (raw) {
            is Uri -> listOf(raw)
            is ArrayList<*> -> raw.filterIsInstance<Uri>()
            else -> emptyList()
        }
        val uri = list.firstOrNull() ?: return
        // 多张只取第一张：编辑器一次只处理一张，剩下几张留在原相册里，比"悄悄只导了
        // 一张、也不说一声"清楚。
        val extra = (list.size - 1).coerceAtLeast(0)
        Thread {
            val copy = runCatching { copySharedToCache(uri) }.getOrNull()
            runOnUiThread {
                if (copy != null) {
                    pendingShare.value = copy
                    if (extra > 0) android.widget.Toast.makeText(
                        this, "已接收 ${extra + 1} 张，先打开第一张", android.widget.Toast.LENGTH_SHORT
                    ).show()
                } else {
                    android.widget.Toast.makeText(
                        this, "读不到分享的图片", android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }.start()
    }

    /** 把分享进来的 Uri 复制进 cache/share，返回自己的 file:// Uri（失败返回 null）。 */
    private fun copySharedToCache(uri: Uri): Uri? {
        val name = runCatching { rawDisplayName(this, uri) }.getOrDefault("")
        val ext = name.substringAfterLast('.', "").lowercase()
            .takeIf { it.length in 2..5 && it.all { c -> c.isLetterOrDigit() } } ?: "jpg"
        val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
        val out = java.io.File(dir, "shared_${System.currentTimeMillis()}.$ext")
        contentResolver.openInputStream(uri)?.use { ins ->
            out.outputStream().use { ins.copyTo(it, 1 shl 16) }
        } ?: return null
        return if (out.length() > 0L) Uri.fromFile(out) else null
    }

    /** 已经在前台时再分享一次：singleTask 不会重建实例，图从这里进来。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedIntent(intent)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpektraScreen(
    onPickPhoto: () -> Unit,
    onPickFile: () -> Unit,
    pendingImport: MutableState<Uri?>,
    pendingShare: MutableState<Uri?> = mutableStateOf(null),
) {
    val ctx = LocalContext.current
    // [r115] 液态玻璃的背景源，提到函数最外层 —— 主屏、底部表、浮层都从这一张
    // 图层取样。它挂在整屏的照片底衬上（见 PhotoBackdrop 的调用处）。
    val liquidSrc = rememberLiquidSource()
    /**
     * 第二级背景源（r122）：**主界面自己**。
     *
     * [liquidSrc] 只录照片底衬 —— 那是给顶栏和参数面板用的。但「关于」「更多」
     * 这类浮层压上来时，它们背后的大半屏是**参数面板和它的文字**，而那不是
     * 底衬的一部分。于是那些表虽然写了 `liquid = …`，玻璃里却只有一片米白，
     * 用户的原话是「并没有真正映射到下面的界面」。
     *
     * 这一块源把整个主界面（底衬 + 顶栏 + 舞台 + 面板）录成一张整屏，
     * 供所有浮层采样。默认 active=false：没人压在上面时不录，成本为零。
     */
    val navSrc = rememberLiquidSource(active = false)
    // [r117] 顶栏实测高度。底衬照片和舞台对齐要靠它。
    var topH by remember { mutableIntStateOf(0) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var engine by remember { mutableStateOf<SpektraEngine?>(null) }
    var engineError by remember { mutableStateOf<String?>(null) }

    var filmVariant by remember { mutableStateOf("kodak_portra_400") }
    var printVariant by remember { mutableStateOf("kodak_portra_endura") }
    // [r93] 黑白相纸的号数（Multigrade 00–5）。只在相纸是黑白纸时有意义，
    // 换成彩色纸时这个值原样留着 —— 再换回黑白纸还是上次那一号。
    var bwGrade by remember { mutableStateOf(BW_GRADE_DEFAULT) }
    // [r17] 胶片本色。这是"为什么 26 支胶片看着一模一样"的总开关。
    //
    // 引擎在 digest() 里读 engine/resources/neutral_print_filters.json：每张相纸 ×
    // 每种光 × **每支胶片**都有一组中性滤片（c/m/y），印相时按它把这支胶片配平到
    // 中性。这是彩扩机/暗房的做法，物理上完全正确 —— 但它的副作用是：18 支彩色负片
    // 全被各自的滤片拉回同一个中性点，印在 Portra Endura 上几乎就是同一张照片。
    // 数据能说明差多少：Fujifilm C200 需要 M70/Y84 才配平，Vision3 500T 只要 M29/Y35，
    // 差 40 CC —— 可两者印出来的平均色只差 1~2/255。
    //
    // 关（默认）：保持这套自动配平，出片与你现在看到的一模一样。
    // 开：所有胶片共用**一套**滤片（该相纸全部胶片补偿量的平均值），于是每支胶片
    //     自身的色偏重新显现 —— 这也是"同一台放大机、同一套滤片"的真实做法。
    var filmTrueColor by remember { mutableStateOf(false) }
    // 由「恢复默认参数」改写色彩模式时，不要再弹那句"原色/校色是什么"的提示 ——
    // 已经有一句"已恢复默认参数"了，两条提示会互相覆盖。
    val colorHintMute = remember { booleanArrayOf(false) }
    var formatIdx by remember { mutableIntStateOf(2) }
    var exposureEv by remember { mutableFloatStateOf(0f) }
    var halationAmount by remember { mutableFloatStateOf(1f) }
    var grainAmount by remember { mutableFloatStateOf(1f) }
    // [r171.9.21] 颗粒的另外两个轴（FrameMatter）：大小与柔和度。
    // 都是**倍率**，1 = 这支胶片本来的样子，所以默认值下出片与以前逐像素相同。
    // 引擎侧：大小 → particle_area_um2（0.2 µm² 基准，按线性尺寸平方折算），
    // 柔和度 → blur（0.65 px 基准，颗粒密度场的模糊 sigma）。
    var grainSize by remember { mutableFloatStateOf(1f) }
    var grainSoft by remember { mutableFloatStateOf(1f) }
    var antihalationRemoved by remember { mutableStateOf(false) }
    // 片边（overscan，RFC-032）：引擎真实片边，参数 schema 已原生支持
    var overscanActive by remember { mutableStateOf(false) }
    var overscanFormat by remember { mutableStateOf("135") }
    var overscanMode by remember { mutableStateOf("strip") }
    var overscanFog by remember { mutableFloatStateOf(1f) }
    var overscanLeaks by remember { mutableFloatStateOf(0f) }
    // [r171.9.21] 漏光拆成两组（FrameMatter 的做法）：贴孔亮边（强度 + 扩散）
    // 与全片柔晕。前两个是孔壁那道亮边的倍数，1 = 扫描仪实测的样子；
    // 全片柔晕是整条片的薄雾，0 = 关（默认关，否则每张老片都像漏了光）。
    var osPerfGlow by remember { mutableFloatStateOf(1f) }
    var osPerfSpread by remember { mutableFloatStateOf(1f) }
    var osHalo by remember { mutableFloatStateOf(0f) }
    // [r171.9.22] 磨损：过片与扫描留下的尘、纤维、划痕。默认全 0 / 1 —— 没碰过
    // 这几个滑杆的配方必须与上一版逐字节相同。
    var osDebris by remember { mutableFloatStateOf(0f) }
    var osDebrisSize by remember { mutableFloatStateOf(1f) }
    var osDebrisStrength by remember { mutableFloatStateOf(1f) }
    var osDebrisFiber by remember { mutableFloatStateOf(0.5f) }
    var osDebrisScratch by remember { mutableFloatStateOf(0f) }
    // [r171.9.23] 「调校」页里哪几个分组是展开的，以及「尘粒」那一组展开没有。
    // 这两份状态原来 remember 在 FormatTab 里 —— 一放大照片，面板整棵树被移出
    // 组合，状态随之丢失，回来时片边已经合上，而用户刚在片边里调参数。折叠状态
    // 是**用户当前在干什么**，必须活得比一棵临时的组合树长，所以提到这里，
    // 并且用 rememberSaveable 扛住观片台横竖切换带来的 Activity 重建。
    var formatOpen by rememberSaveable(stateSaver = listSaver(
        save = { it.toList() }, restore = { it.toSet() }
    // [第 34 轮] 默认展开「00 画幅」+「02 片边」：正式版「调校」页直接可见片边开关，
    // 不再需要钻进「高级调校」二级页才能找到；其余 01/03–08 仍在高级调校按旧序排列。
    )) { mutableStateOf(setOf(0, 2)) }
    var debrisOpen by rememberSaveable { mutableStateOf(false) }
    // [r171.9.24] 「调校」页的滚动位置。和 formatOpen 同一个理由：放大照片时
    // 页签内容整棵被移出组合（收起态不画内容），rememberScrollState 会跟着丢，
    // 面板拉回来就停在最顶上。放在这里，它就比那棵临时的组合树活得久。
    val formatScroll = remember { ScrollState(0) }
    // [r98] 漏光的形态：auto（原来的随机小光斑）/ band（贴边一条长光带）/
    // wash（整条边泛白）/ spot（快门帘针孔的斑点）。引擎侧只换 σs/σt 的取法。
    var overscanLeakKind by remember { mutableStateOf("auto") }
    var overscanGate by remember { mutableStateOf("auto") }
    var overscanHoles by remember { mutableStateOf("white") }
    var overscanCarrier by remember { mutableStateOf("none") }
    // [r43] 半格组：两格 18×24 拼成一条 37×24 交给引擎的 overscan_pair
    var pairActive by remember { mutableStateOf(false) }
    // [r43] 数字中间片：跳过相纸，出平淡中性的底片扫描
    var diActive by remember { mutableStateOf(false) }
    // 叠片前的原片：撤销时重新导入它
    var compositeFrom by remember { mutableStateOf<Uri?>(null) }
    var compositeBusy by remember { mutableStateOf(false) }
    // [r171.9.24] 导入新照片时是否保留当前调整。默认**不保留** —— 上一张的片边/
    // 日期/暗房对下一张没有意义（用户原话：调完一张再导一张，所有内容都恢复默认）。
    // 只有"叠片"和"撤销叠片"这两个内部导入例外：它们是从当前这张派生出来的，
    // 用户正在那条路上，把设置清掉等于把他的叠片结果一起清了。
    var keepSettingsOnImport by remember { mutableStateOf(false) }
    // [r171.9.28] 冲洗引擎与 FotoFilm 的独立状态。
    //
    // FotoFilm 的参数**不进** RecipeSpec 那 76 项表：那张表用闭包直接绑 MainActivity
    // 里 Deyva 的 `by remember` 变量，键名与引擎字段一一对应；混进第二套语义会在
    // 存配方、套配方、buildDelta 三处同时出错。
    val engineKind = EngineChoice.current
    var fotuCfg by remember { mutableStateOf(FotufilmCfg()) }
    // [r171.9.38] FotoFilm 的撤销 / 重做。Deyva 的 undoStack 存的是 76 项表快照，
    // 和这边的设置完全是两套；之前只有 Deyva 有撤销按钮，FotoFilm 没有。
    val fotuUndoStack = remember { mutableStateListOf<String>() }
    val fotuRedoStack = remember { mutableStateListOf<String>() }
    val fotuHistSilentUntil = remember { longArrayOf(0L) }
    fun fotuUndoOnce(): Boolean {
        if (fotuUndoStack.size < 2) return false
        fotuRedoStack.add(fotuUndoStack.removeAt(fotuUndoStack.lastIndex))
        fotuHistSilentUntil[0] = System.currentTimeMillis() + 700
        fotuCfg = FotufilmRecipe.apply(fotuUndoStack.last(), fotuCfg)
        return true
    }
    fun fotuRedoOnce(): Boolean {
        val s = fotuRedoStack.lastOrNull() ?: return false
        fotuRedoStack.removeAt(fotuRedoStack.lastIndex)
        fotuUndoStack.add(s)
        fotuHistSilentUntil[0] = System.currentTimeMillis() + 700
        fotuCfg = FotufilmRecipe.apply(s, fotuCfg)
        return true
    }
    // 基线：进入 FotoFilm 时先记一份当前状态，第一次改动才能撤回来
    LaunchedEffect(engineKind) {
        if (engineKind == EngineKind.FOTU && fotuUndoStack.isEmpty())
            fotuUndoStack.add(FotufilmRecipe.snapshot(fotuCfg))
    }
    // [r171.9.41] 撤销粒度：一次连续拖动 = 一步。
    // 旧实现用 LaunchedEffect(fotuCfg) + 280ms 去抖，慢速拖动会被切成多步；
    // 现在由面板在 pointer up（TickerSlider.onValueChangeFinished）和离散控件
    // 提交时显式调用本函数压栈，280ms 只留给预览节流，不再参与历史栈。
    fun fotuCommit() {
        if (engineKind != EngineKind.FOTU) return
        if (System.currentTimeMillis() < fotuHistSilentUntil[0]) return
        val s = FotufilmRecipe.snapshot(fotuCfg)
        if (fotuUndoStack.lastOrNull() == s) return
        fotuUndoStack.add(s)
        if (fotuUndoStack.size > 80) fotuUndoStack.removeAt(0)
        fotuRedoStack.clear()
    }
    val fotuScroll = remember { androidx.compose.foundation.ScrollState(0) }
    // 引擎是否可用只在切引擎时重算：档案是文件，不会在第 60 帧变出来。
    val fotuReady = remember(engineKind) { FotufilmEngine.available }
    val fotuUnavailableReason = remember(engineKind) {
        if (fotuReady) null else FotufilmEngine.unavailableReason(ctx)
    }
    // 首次真机排查最需要的一条：库有没有载入、内核在不在、档案有没有。
    // 不铺档案（hasAnyPack 只看不写），所以这行不会拖慢启动。
    LaunchedEffect(Unit) {
        Diagnostics.log(
            "fotu",
            "host=${FotufilmEngine.available} stocks=${FotufilmCatalog.films().size} " +
                "reason=${FotufilmEngine.unavailableReason(ctx) ?: "ok"}",
        )
    }

    // [r171.9.27] 换片时是否恢复默认调整。r171.9.24 起默认开（上一张的片边/日期/
    // 暗房不该带到下一张）；关掉后导入新片沿用上一张的全部调整。持久化在 lab_prefs，
    // 开关放在「关于」页 —— 这是"使用习惯"，不属于某一张照片的配方。
    var resetOnImport by remember {
        mutableStateOf(ctx.getSharedPreferences("lab_prefs", Context.MODE_PRIVATE)
            .getBoolean("resetOnImport", true))
    }
    // [r171.9.56] 启动是否恢复上次所用引擎；关 = 每次启动都进 Deyva 引擎。
    var rememberEngine by remember { mutableStateOf(EngineKind.rememberEnabled(ctx)) }
    // 片边上是否印字（胶片厂商的边码）。留个开关：
    // ① 有人就喜欢只有边、没有字；② 排查时可一键回到"完全不印字"的行为对照。
    var overscanEdgeText by remember { mutableStateOf(true) }
    var overscanCameraSeed by remember { mutableIntStateOf(1) }
    var overscanFrameSeed by remember { mutableIntStateOf(1) }
    // 取景：裁剪窗的中心（归一化到源图）与放大倍数。zoom = 1 就是"能放下的最大门幅窗"，
    // 也就是以前那个居中裁切；放大只能往里收，所以永远不会裁到源图外面。
    var osCropCx by remember { mutableFloatStateOf(0.5f) }
    var osCropCy by remember { mutableFloatStateOf(0.5f) }
    var osZoom by remember { mutableFloatStateOf(1f) }
    var showOsFrame by remember { mutableStateOf(false) }
    // 日期后背（RFC-031）：相机在底片上烧的日期/拍摄数据。与片边同属"拍摄层"
    // （SHOOT，非 live），改一次就要重冲一次负片。
    var dateBack by remember { mutableStateOf(DateBackCfg()) }
    // 照片的拍摄日 [年, 月, 日]（EXIF DateTimeOriginal）；没有 EXIF 时用当天，
    // 与相机日期后背没设时间就跑一样。
    var photoDate by remember { mutableStateOf<IntArray?>(null) }
    // 拍摄数据行（RFC-033）：`1/250 F5.6 A +0.3 24mm`，style=data 时印这一行。
    var photoDataLine by remember { mutableStateOf("") }
    var renderTick by remember { mutableIntStateOf(0) }
    var overscanFrameNumber by remember { mutableIntStateOf(0) }     // 0 = 用随机种子（引擎语义）
    var section by remember { mutableIntStateOf(0) }   // 0=胶片 1=相纸

    // [r171.9.102] 上游 SpektraLab 2.4.1 / iOS 1.4.0 的「漏光骰子（Shuffle）」与
    // 「相机自带（Camera's Own）」。骰子只重掷漏光的位置与形态（overscan_frame_seed
    // + overscan_leak_kind，宿主 rebate 用 rfr），不动片边纹理与帧号；「相机自带」
    // 还原到本次掷骰子前的漏光。两套引擎一起掷，切引擎时不脱节。
    var leakBackup by remember { mutableStateOf<LeakShuffleBackup?>(null) }
    fun shuffleLeak() {
        if (leakBackup == null) leakBackup = LeakShuffleBackup(
            frameSeed = overscanFrameSeed,
            leakKind = overscanLeakKind,
            leaks = overscanLeaks,
            rebateFrameSeed = fotuCfg.rebateFrameSeed,
            rebateLeaks = fotuCfg.rebateLeaks,
        )
        overscanFrameSeed = 1 + (Math.random() * 1e6).toInt()
        val kinds = arrayOf("auto", "band", "wash", "spot")
        overscanLeakKind = kinds[(Math.random() * kinds.size).toInt()]
        if (overscanLeaks <= 0.01f) overscanLeaks = 0.8f
        fotuCfg = fotuCfg.copy(
            rebateFrameSeed = 1f + (Math.random() * 999f).toFloat(),
            rebateLeaks = if (fotuCfg.rebateLeaks <= 0.01f) 0.8f else fotuCfg.rebateLeaks,
        )
        fotuCommit()
        renderTick++
    }
    fun restoreCameraLeak() {
        val b = leakBackup ?: return
        overscanFrameSeed = b.frameSeed
        overscanLeakKind = b.leakKind
        overscanLeaks = b.leaks
        fotuCfg = fotuCfg.copy(rebateFrameSeed = b.rebateFrameSeed, rebateLeaks = b.rebateLeaks)
        fotuCommit()
        leakBackup = null
        renderTick++
    }
    /** 随机片边：换一卷新片基，两套引擎的片边纹理、帧号与漏光种子一起重排。 */
    fun shuffleEdge() {
        overscanCameraSeed = 1 + (Math.random() * 1e6).toInt()
        overscanFrameSeed = 1 + (Math.random() * 1e6).toInt()
        overscanFrameNumber = 0
        fotuCfg = fotuCfg.copy(
            rebateCamSeed = 1f + (Math.random() * 999f).toFloat(),
            rebateFrameSeed = 1f + (Math.random() * 999f).toFloat(),
            rebateFrameNo = 0f,
        )
        fotuCommit()
        renderTick++
    }
    var thumbReq by remember { mutableIntStateOf(0) }  // 缩略图渲染请求版本号，用于取消过期的缩略图渲染

    // [r33] previewBase 是引擎冲洗出来的原图，preview 是套过 Layer 2 之后真正显示的那张。
    //
    // 拆成两个状态不是为了整洁，是因为调色**不需要重新冲洗**：拖一下色温就重冲一遍负片
    // （几百毫秒到几秒）的话，这一整页滑杆就全是死的。有了 previewBase，调色只是拿它
    // 再跑一遍 Layer 2（十几毫秒），这才是实时。
    // [r105] 「这一帧是用多少 EV 渲出来的」。EV 拖动跟手靠它算差值：
    // 拖滑杆只改值不重渲（一次重渲 300–800ms），画面一动不动会让人以为滑杆坏了。
    // 渲染完成后这个值追上 exposureEv，叠加层自动消失，看到的就是引擎真出图。
    var renderedEv by remember { mutableFloatStateOf(0f) }
    var previewBase by remember { mutableStateOf<Bitmap?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    // [r43.1] 最近一次冲洗失败的原因。以前渲染返回 null 时界面只有一个转不完的圈：
    // "数字中间片"在 Android 上缺一个着色器，引擎整帧返回 null，用户看到的就是
    // 「一直显示冲洗中」。失败必须说出来，而且要说清是哪一步，否则只能靠猜。
    var renderFail by remember { mutableStateOf<String?>(null) }
    // [r37] 与 previewBase 配套的 16 bit 原帧。调色走 Layer2.apply16 —— 先降到 8 bit
    // 再拉曲线，斜率大于 1 的段落会空出色阶，就是"幅度稍大就断层"。渲染失败的帧这里是 null，
    // 调色会自动退回 8 bit 路径（画面正确，只是断层会回来）。
    var renderRaw by remember { mutableStateOf<Frame16?>(null) }
    // Layer 2 参数，以及曲线背后那张直方图（从**调色之后**的图算，所以它反映的是输出）
    var tone by remember { mutableStateOf(Layer2.Cfg()) }
    var toneHist by remember { mutableStateOf<Layer2.Hist?>(null) }
    // r171.9：场景宽容度。开启后每次渲染顺带测一次（引擎只测不渲）。
    var latitudeOn by remember { mutableStateOf(false) }
    var latitudeJson by remember { mutableStateOf<String?>(null) }
    /** 宽容度建议的 params_delta。必须让后台渲染线程立即读到——
     *  Compose MutableState 的写入要等重组，doRender 在线程里会读到旧值（实测
     *  提交后节点只生效一帧，下一帧 active 又变 0）。所以用 AtomicReference。 */
    val latitudeDeltaRef = remember { java.util.concurrent.atomic.AtomicReference<String?>(null) }
    var photoBmp by remember { mutableStateOf<Bitmap?>(null) }
    var photoData by remember { mutableStateOf<Triple<FloatArray, Int, Int>?>(null) }
    var thumbSrc by remember { mutableStateOf<Triple<FloatArray, Int, Int>?>(null) } // 缩略图专用小尺寸源（长边 ThumbStore.SRC_EDGE），避免每次拿全尺寸 float 渲染
    // [r38] 缩略图分两层，和主图完全同一个道理：
    //   thumbBase  = 引擎冲洗出来的原样（这也是磁盘缓存里存的那一份）；
    //   thumbCache = 套过 Layer 2 之后真正显示在格子里的那张。
    // 之前只有一层，于是"调完色看胶片条还是原色"—— 用户拿它挑胶片，看到的是错的。
    // 拆开之后调色不必重渲引擎（那要几秒），只是把已有的十几张小图重跑一遍 Layer 2。
    var thumbBase by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    var thumbCache by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    // r148.4：`thumbBase = thumbBase + 新几张` 是**读改写**，而写入点分布在两条
    // Dispatchers.Default 协程上（补渲 effect 与 renderTick effect），并发时后写的
    // 那份快照会把先写的那批覆盖掉 —— 刚渲好的缩略图静默消失，然后被补渲循环再渲一遍。
    // 换照片/切原色时的 clear 也一样要串进来。快照 state 本身允许跨线程写，
    // 需要串的只是"读—合并—写"这一小段。
    val thumbLock = remember { Any() }
    /**
     * 胶片/相纸网格**此刻真正显示**的那批型号（r146）。
     *
     * 以前缩略图一进页面就渲全部（122 支 × ~100ms = 12 秒），可屏幕上一屏只有 9 格。
     * 现在只渲看得见的这一组（厂商×系列，≤32 格）；切系列时 thumbReq++ 重新渲。
     * 磁盘缓存（ThumbStore）仍然兜底，看过一次就永久命中。
     */
    var visibleStock by remember { mutableStateOf<List<String>>(emptyList()) }
    // [r9] 当前照片的指纹：磁盘缩略图按它分文件名，换照片即失效，同一张照片重开 App 直接命中
    var thumbPhotoKey by remember { mutableStateOf("") }
    var session by remember { mutableLongStateOf(0L) }
    var sourceW by remember { mutableIntStateOf(0) }
    // [r40] 相机原生尺寸（RAW 导入时由解码器回报；非 RAW 为 0）。用来区分
    // 「工作源」与「原生」—— 导出面板要如实说明这两者。
    var nativeW by remember { mutableIntStateOf(0) }
    var nativeH by remember { mutableIntStateOf(0) }
    var sourceH by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var showLog by remember { mutableStateOf(false) }
    var showGallery by remember { mutableStateOf(false) }
    // [r68] 机内相机：铺满的普通 Composable，和相册同一层，返回逐级退
    var showCamera by remember { mutableStateOf(false) }
    // [r50] 已导出胶片：底部状态栏的片条按钮打开；live 页叠在它上面（同一个窗口，返回逐级）
    var showExports by remember { mutableStateOf(false) }
    // [第11轮] 调色 6 组已直接释放到调色主页；仅保留出片「高级调校」二级页
    var advancedOpen by remember { mutableStateOf(false) }
    var livePair by remember { mutableStateOf<Pair<ExportRecord, Int>?>(null) }
    var exportsTick by remember { mutableIntStateOf(0) }
    var exportsCount by remember { mutableIntStateOf(0) }
    // 观片台：从相册进入时把列表带过来，退出后回到相册
    var lightTablePhotos by remember { mutableStateOf<List<GalleryPhoto>?>(null) }

    // ---- 屏幕方向：主界面恒定竖屏 ----
    //
    // 这里的每一页都是按竖屏一件事一件事排下来的（顶栏 / 画布 / 胶片条 / 底部参数）。
    // 横过来只会把它们挤成一团 —— 用户从相机或别的界面转回来时看到的就是那种"紧凑、
    // 混乱"。所以主界面**锁竖屏**。
    //
    // 观片台例外，而且从 r93 起是**两个方向都行**：它的位置与大小全按 dp 存在世界坐标里，
    // 转屏只是让灯箱变大变小，片子不跟着缩放也不跳动，横竖本来就都能用。之前把它锁死
    // 在 SENSOR_LANDSCAPE，是把"设计给横屏"当成了"只能用横屏"—— 竖着拿手机的人一进
    // 观片台，画面整个转过去，退出来再转回来，手感就是"竖屏没了"。
    //
    // [r148.5] 但 FULL_SENSOR 是**绕过用户方向锁定**的：用户在下拉栏里锁了竖屏，一进
    // 观片台照样横过去 —— 等于这个 App 不认他刚下的指令。现在先读系统自动旋转开关：
    //   · 允许旋转 → FULL_SENSOR，横竖跟着手走（r93 的行为）；
    //   · 已锁定   → 维持 PORTRAIT，观片台不横置；观片台里会显示一颗「横置」按钮，
    //               点它告诉用户"先去系统里关掉方向锁定"。
    // 开关状态用 ContentObserver 跟着走，在观片台里下拉关掉旋转会立刻生效。
    //
    // 相机自己会锁横屏、退出时还原（CameraScreen 里那段 DisposableEffect），
    // 这里在 showCamera 期间先不动手，免得两边抢同一面旗。
    val hostActivity = LocalContext.current as? Activity
    val lightTableOpen = lightTablePhotos != null
    val autoRotate = rememberAutoRotateEnabled()
    DisposableEffect(lightTableOpen, showCamera, autoRotate) {
        if (!showCamera) {
            runCatching {
                hostActivity?.requestedOrientation =
                    if (lightTableOpen && autoRotate) ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
                    else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
        onDispose { }
    }
    // [r30] 「关于」现在是独立面板：构建校验状态 + 两份许可证全文 + 源码入口
    var showAbout by remember { mutableStateOf(false) }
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
    // ===== 柔光镜（r98）=====
    // 引擎侧 API-SPEC §21.5：E_out = (1-p)E + p(K*E)，K 是四支真实柔光镜之一的
    // PSF（black pro mist / pro mist / glimmerglass / cinebloom）。它是 SHOOT 层
    // ——柔光镜在镜头前，改的是落在负片上的光，所以换档要重冲负片。
    // 默认全关、默认值就是引擎的默认值，打开之前一帧都不会变。
    var diffusionActive by remember { mutableStateOf(false) }
    var diffusionFamily by remember { mutableStateOf("black_pro_mist") }
    // [r103] 0.5 在预览上只有约 1.3 px 等效模糊（黑柔），等于没开；1.0 是常用档。
    var diffusionStrength by remember { mutableFloatStateOf(1f) }
    var diffusionWarmth by remember { mutableFloatStateOf(0f) }
    var diffusionScale by remember { mutableFloatStateOf(1f) }
    // [r102] 三层结构。1f = 原厂；intensity 是配比（引擎侧归一化），size 是 λ 倍率。
    var diffusionCoreInt by remember { mutableFloatStateOf(1f) }
    var diffusionCoreSize by remember { mutableFloatStateOf(1f) }
    var diffusionHaloInt by remember { mutableFloatStateOf(1f) }
    var diffusionHaloSize by remember { mutableFloatStateOf(1f) }
    var diffusionBloomInt by remember { mutableFloatStateOf(1f) }
    var diffusionBloomSize by remember { mutableFloatStateOf(1f) }
    // [r99] 星芒（十字衍射）。和柔光镜并列但独立：柔光镜是散射，星芒是衍射，
    // 两支可以同时开（先柔光后星芒，与真实叠镜顺序一致）。同样只在打开时下发，
    // 关着的时候引擎那条路径一个字节都不走。
    var starActive by remember { mutableStateOf(false) }
    var starStrength by remember { mutableFloatStateOf(0.6f) }
    var starLength by remember { mutableFloatStateOf(1f) }
    // ===== 负片反差（r38）=====
    //
    // 引擎里叫 density_curve_gamma：它把负片密度曲线的**横轴**（log 曝光）按 1/gamma 缩放。
    // 曲线形状不变、横轴被拉伸 —— 所以局部斜率整体除以 gamma：
    //   gamma > 1 → 更平（灰、宽容度大）；gamma < 1 → 更硬（反差大、更容易黑死或白死）。
    // 范围 0.2…4（params.cpp:59），1.0 是胶片原样。
    //
    // 之前 App 从来没下发过这一项：引擎支持 0.2–4，界面上却没有入口，是自查里唯一一个
    // 「引擎有、用户碰不到」的功能。它属 SHOOT 层，改一次要重冲负片，所以和「胶片曝光」
    // 一样只在松手后提交。
    var densityGamma by remember { mutableFloatStateOf(1f) }
    // ===== 对比度蒙版（r33，RFC-024）=====
    //
    // 这是暗房里的**遮挡（dodge）与加光（burn）**的自动化版本：引擎在印相时按画面
    // 结构分区改变曝光，让高光侧多曝几档、阴影侧少曝几档。它改的是印相曝光，
    // 不是像素 —— 所以拉高光不会连带把云也压平，这是像素曲线给不了的东西。
    //
    // 全在 PRINT 层：改一次只重印相纸，不重冲负片（见 PRINT_LAYER_KEYS）。
    // 但 scale 变会重算一遍高斯（上游实测 45MP 上 260–600ms），所以 UI 只在松手后生效。
    var cmActive by remember { mutableStateOf(false) }
    var cmHighlights by remember { mutableFloatStateOf(0f) }  // 0–3 档，高光侧提亮
    var cmShadows by remember { mutableFloatStateOf(0f) }     // 0–3 档，阴影侧压暗
    var cmCore by remember { mutableFloatStateOf(1f) }        // 0–3 档，中间调保护带半宽
    var cmScale by remember { mutableFloatStateOf(0.03f) }    // 0.002–0.12，蒙版空间尺度
    // ===== 几何：旋转 / 90°转 / 翻转 / 裁剪（r11，第 2 批）=====
    // 片边开启时全部锁住（上游 CropSection / RFC-032 §17.5：画面按片门比例装框，
    // 裁剪被片边占用）。这样可以保证绝不会破坏 r8 修好的片门画面。
    var rotationDeg by remember { mutableFloatStateOf(0f) }
    var quarterTurns by remember { mutableIntStateOf(0) }
    var flipH by remember { mutableStateOf(false) }
    var flipV by remember { mutableStateOf(false) }
    var cropRatioIdx by remember { mutableIntStateOf(0) }   // 0 = 原始（不裁）
    // r169：画布色域。默认 sRGB 保持既有观感；选工作空间色域时引擎按该色域编码，
    // 屏幕显示端由 GamutProof 变换回 sRGB，导出端按目标色域嵌 ICC。
    var canvasGamut by remember { mutableStateOf("sRGB") }
    // r169：3FR 机内裁切（归一化矩形）。导入哈苏 3FR 时从 MakerNote 0x0059 读出，
    // 作为初始裁剪；用户手动动裁剪/拉直/转向或 Reset 时清掉，避免和用户意图打架。
    var cameraCrop by remember { mutableStateOf<HasselbladCrop.Rect?>(null) }
    // ===== 片边 / 日期补全（r11，第 3 批）=====
    var overscanFNumber by remember { mutableFloatStateOf(0f) }      // 0 = 不印光圈
    // 日期距画框边缘的距离（mm，仅 placement=frame 有效）。**默认必须等于引擎默认值**
    // 3.0 / 2.4（params.hpp:237），否则一传 0 就把日期贴到边角上，等于改变了现有出片。
    var dateInsetX by remember { mutableFloatStateOf(3f) }
    var dateInsetY by remember { mutableFloatStateOf(2.4f) }
    // ===== 输出模式（r11，第 4 批）=====
    // scan_film = 跳过相纸直接看底片（上游的 No Print Profile，带橙色 mask）。
    var scanFilm by remember { mutableStateOf(false) }
    // r171：正片免纸。开 + 选到正片时自动切直扫（跳过相纸）；关则保持相纸路径。
    var autoScanPositive by remember { mutableStateOf(false) }
    // r171.2：实际是否直扫 = 用户手动选的，或"正片免纸"规则对正片生效。
    // 这是**派生值**，不写回 scanFilm —— 所以任何点击都不需要联动修改别的状态。
    val effectiveScan = scanFilm || (autoScanPositive && isPositiveFilm(filmVariant))
    // [r93] 号数只在这三种条件下才真的下发：选的是黑白纸、没跳过印相、没直扫底片。
    // 直扫底片印的是底片本身，中间片更是绕开了相纸 —— 两者都不该被号数影响。
    val bwPaperActive = isBwPaper(printVariant) && !scanFilm && !diActive
    // 导出用的源片信息：命名 token 的「原片名」，以及导出时继承 EXIF 的来源。
    // 不给源片留下引用就只能瞎编文件名、也拿不到相机/镜头/曝光 —— 这两项都在导入时记一次。
    var srcName by remember { mutableStateOf("IMG") }
    var srcUri by remember { mutableStateOf<android.net.Uri?>(null) }
    // [r171.9.60] FotoFilm 自动影调：用小样探针拟合曝光/高光/阴影，结果一次性写回 cfg（一步历史）。
    var fotuAutoBusy by remember { mutableStateOf(false) }
    var fotuAutoNote by remember { mutableStateOf<String?>(null) }
    val fotuAutoScope = rememberCoroutineScope()
    fun fotuAutoAdjust() {
        if (fotuAutoBusy) return
        if (engineKind != EngineKind.FOTU) return
        val uri = srcUri
        if (uri == null) { fotuAutoNote = "还没有照片，先导入一张"; return }
        val base = fotuCfg
        fotuAutoBusy = true
        fotuAutoNote = "正在用小样拟合曝光、高光与阴影…"
        fotuAutoScope.launch {
            val fit = withContext(Dispatchers.IO) {
                val small = decodeFotuSource(ctx, uri, maxEdge = 480)
                if (small == null) null else try {
                    FotoFilmAutoAdjust.fit(ctx, small, base, 480)
                } finally { small.recycle() }
            }
            if (fit == null) {
                fotuAutoNote = "自动影调失败：读不到源图"
            } else if (!fit.ok) {
                fotuAutoNote = "自动影调失败：${fit.note}"
            } else {
                fotuCfg = fotuCfg.copy(exposureEv = fit.ev, highlights = fit.highlights, shadows = fit.shadows)
                fotuCommit()
                fotuAutoNote = "已套用 · ${fit.note}（中位 " +
                    "%.2f→%.2f".format(java.util.Locale.US, fit.medianBefore, fit.medianAfter) + "）"
                Diagnostics.log("fotu", "auto-adjust ${fit.note} med=" +
                    "%.3f->%.3f".format(java.util.Locale.US, fit.medianBefore, fit.medianAfter) +
                    " p02=${"%.3f".format(java.util.Locale.US, fit.p02)} p98=${"%.3f".format(java.util.Locale.US, fit.p98)}")
            }
            fotuAutoBusy = false
        }
    }

    // [r11·第0批] 上一次成功渲染用的 delta。用它判断「这次是不是只改了 PRINT 层」：
    // 是则走 spk_reprint 复用负片缓存（免重冲，切相纸从数秒降到毫秒级）。
    // 用 AtomicReference 而不是 Compose 状态：它由渲染线程写、渲染线程读，
    // 不该触发重组。
    val lastRenderedDelta = remember { java.util.concurrent.atomic.AtomicReference<String?>(null) }
    // [r128] 参数回读校验的指纹：八个布尔没变就不解析整份 params。
    val lastVerifiedFlags = remember { java.util.concurrent.atomic.AtomicReference("") }
    // [r128] 上一次解曝光是针对哪个会话的。换图 = 换会话 = 必须重解一次，
    // 用会话号而不是布尔量，这样它自己会复位，不需要在每个 open 点手动清。
    val solvedSession = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    var showExport by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    // [r171.9.28] FotoFilm 的导出表：格式比 Deyva 少（没有 HDR/DNG/HEIF），
    // 因为它的输出就是"一张冲洗好的照片"，没有增益图也没有线性 DNG 那条路。
    var showFotuExport by remember { mutableStateOf(false) }
    var fotuExporting by remember { mutableStateOf(false) }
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
    // [r108] 让 iosTap / RevealOnEnter 这些"深层组件"也能读到同一个开关。
    // 它们在几十个地方被调用，逐层传参既吵又容易漏，用一次性同步的全局量最省。
    androidx.compose.runtime.SideEffect { Motion.reduce = reduceMotion }

    var progress by remember { mutableStateOf(listOf(
        ProgressStep("解码"), ProgressStep("胶片"), ProgressStep("印放"), ProgressStep("扫描"), ProgressStep("存储"))) }

    // 当前照片是否 RAW（决定引擎 input_color_space：RAW→线性 ProPhoto，栅格→sRGB）
    var photoIsRaw by remember { mutableStateOf(false) }

    fun setStep(i: Int, done: Boolean, active: Boolean) {
        mainHandler.post { progress = progress.mapIndexed { j, s -> if (j == i) s.copy(done = done, active = active) else s.copy(active = false) } }
    }

    // [r9] 缩略图那一支也要的那几行"照片是什么颜色、按什么片幅处理"：和 buildDelta 的一段同源，
    // 否则缩略图会被引擎按默认（线性 ProPhoto）解释 sRGB 照片 —— 全部发灰，看不出各胶片的差别。
    //
    // [r105] 以前这里是第二份手写、buildDelta 里是第三份，两边靠注释提醒"要保持一致"。
    // 缩略图颜色和主图对不上过一次，就是这种结构造成的。现在只有一个产出点。
    fun colorFormatKeys(inRaw: Boolean, forThumb: Boolean = false): String =
        "\"input_color_space\":\"${if (inRaw) "ProPhoto RGB" else "sRGB"}\"," +
        "\"input_cctf_decoding\":${!inRaw}," +
        // 缩略图固定 sRGB：缓存 key 里没有色域，切画布色域时不必整套失效重渲，
        // 格子里看到的仍是稳定的"这支片长什么样"。主渲染才用可选的画布色域。
        "\"output_color_space\":\"${if (forThumb) "sRGB" else canvasGamut}\"," +
        "\"film_format_mm\":${FORMAT_MM[formatIdx]},"

    fun inputDelta(): String = colorFormatKeys(photoIsRaw, forThumb = true)
    fun buildDelta(inputRawOverride: Boolean? = null): String = buildString {
        append("{\"film_stock\":\"${filmVariant}\",\"print_stock\":\"${printVariant}\",")
        // 数字中间片：引擎在 pipeline 里把印相换成"扫描底片"，出的是密度不是相纸反差。
        // 只对彩色负片有意义（引擎自己对反转片/黑白会忽略），所以照实下发即可。
        //
        // [r49.1] **必须每帧显式下发 true / false**。引擎的 apply_delta() 只写 delta
        // 里出现过的键（params.cpp `for (const auto& kv : delta.fields())`），没出现的
        // 保持原值。原来只在打开时写 true，于是关掉开关只是宿主不再套 DI 视图，
        // 引擎那边 digital_intermediate 仍是 true —— 它继续吐 Cineon 码值（参考白
        // 685/1023 ≈ 171/255），Kotlin 却把码值直接当画面显示：整张图又灰又淡、
        // 饱和度和反差一起塌掉。这和 r11.1 的 overscan、日期后背是同一个坑。
        append("\"digital_intermediate\":${diActive && !effectiveScan},")
        append("\"exposure_compensation_ev\":${exposureEv},")
        // —— 相机侧（r11 第 1 批）——
        // camera_filter 为空 = 不装滤色片（引擎认 ""）。它会重塑"照片由什么光组成"，
        // 但片边/雾/日期后背不过镜头，所以只影响画面。
        // auto_exposure_method 只影响下面 solve("exposure") 的测光结果；默认值与引擎
        // 默认一致（center_weighted），不动它时出片不变。
        append("\"camera_filter\":\"${cameraFilter}\",")
        append("\"auto_exposure_method\":\"${autoExposureMethod}\",")
        append("\"lens_blur_um\":${lensBlurUm},")
        // 色彩空间匹配：栅格照片是 sRGB 编码值(byte/255f)，引擎 input_cctf_decoding 需开，先线性化再配光，
        // 否则把编码值当线性会整体偏暗；RAW 解码输出已是线性 ProPhoto，input_cctf_decoding 保持 false。
        // input 对齐来源，output 固定 sRGB(预览 bitmap 默认 sRGB)。
        // [r105] 这四个键（input_color_space / input_cctf_decoding / output_color_space /
        // film_format_mm）原先在这里和 inputDelta() 里**各写一遍**，靠注释提醒"要一致" ——
        // 那又是一份影子契约，缩略图和主图颜色错配过一次就是这么来的。
        // 现在只有一个产出点 colorFormatKeys()。
        append(colorFormatKeys(inputRawOverride ?: photoIsRaw))
        // 光晕完全对齐开源原版：halation_active 默认 true、boost_ev 默认 0，
        // per-stock 强度由引擎 apply_halation_preset 按 profile 的 antihalation(strong/weak) 自动设置
        append("\"halation_active\":true,\"halation_boost_ev\":0.0,")
        append("\"antihalation_removed\":$antihalationRemoved,")
        append("\"halation_amount\":$halationAmount,")
        // [r170] spk_highlight_headroom kernel 已移植，去碳层胶片(CineStill:
        // antihalation=no → back_reflection=true)现在能拿到数字画面被削掉的高光余量。
        // 每帧显式下发固定 4.0 EV（引擎默认），和上游一致。
        // [r49.1] 必须每帧下发：delta 只写出现过的键，漏掉会残留上一次的值。
        append("\"halation_headroom_ev\":4.0,")
        // [r94] 颗粒 = 滑杆强度 × 这支胶片自己的颗粒度。引擎只有一个标量，它不知道
        // 自己冲的是 Tri-X 还是 Ektar —— 不乘的话换胶片颗粒纹丝不动。
        // 黑白片还要把 sublayers 关掉：分层是三层乳剂各结各的晶，一层乳剂的片子
        // 分三层等于凭空造三份噪声（上游 Stock.swift:345 对单色片就是这么发的）。
        val grainEff = StockGrain.amount(filmVariant, grainAmount)
        val grainOn = grainEff > 0f
        append("\"grain_active\":$grainOn,\"grain_amount\":$grainEff,")
        // [r171.9.21] 颗粒的大小与柔和度。引擎默认是 0.2 µm² / 0.65 px，
        // 两个倍率都乘在默认值上，所以 1× 时下发的是引擎原本的数字。
        // 面积按线性尺寸的平方折算：把颗粒"放大一倍"就是面积乘四。
        // 每帧显式下发（apply_delta 只写出现过的键，漏掉会残留上一张的值）。
        append("\"grain_particle_area\":${0.2f * grainSize * grainSize},")
        append("\"grain_blur\":${0.65f * grainSoft},")
        append("\"grain_sublayers_active\":${grainOn && !StockGrain.isMono(filmVariant)}")
        // —— 胶片细节强度（r11 第 1 批）——
        // 这三个在引擎里默认都开着且 amount=1.0（params.hpp：DirCouplers.active=true、
        // Glare.active=true、Halation.scatter_amount=1.0）。以前宿主一个都没下发，
        // 等于只能用默认强度；现在显式给值，默认 1.0 时与原来完全一致。
        // 注意 halation_amount 已有独立滑杆（0…4），这里是**散射**分量，不是同一项。
        append(",\"glare_active\":true,\"glare_amount\":${glareAmount},")
        append("\"dir_couplers_active\":true,\"dir_couplers_amount\":${dirCouplersAmount},")
        // [r38] 负片反差。放这儿是有讲究的：它必须和其它 film_render 参数一起下发，
        // 且**默认 1.0 时不改变任何现有出片**（引擎默认就是 1）。它是 SHOOT 层，
        // 一旦不等于 1 就会触发重冲负片 —— PRINT_LAYER_KEYS 里没有它，这正是对的。
        append("\"density_curve_gamma\":${densityGamma},")
        // 这一行**不能**以逗号结尾：紧接着的片边分支自己就以逗号开头，
        // 多一个逗号就成了 `1.0,,"overscan_active"`，引擎解析器读下一个 key 时报
        // "expected a string at byte N"，整帧渲染失败（r11 初版即此错，画面全黑）。
        append("\"halation_scatter_amount\":${halationScatter},")
        // [r98] 柔光镜。关掉时只发 active=false：型号/强度一个都不发，
        // 引擎的 DiffusionFilterParams 保持默认（strength 0.5 等），但因为
        // active=false，node_lens_blur 走的是原封不动的那条路径。
        append("\"diffusion_filter_active\":$diffusionActive,")
        if (diffusionActive) {
            append("\"diffusion_filter_family\":\"$diffusionFamily\",")
            append("\"diffusion_filter_strength\":$diffusionStrength,")
            append("\"diffusion_filter_spatial_scale\":$diffusionScale,")
            append("\"diffusion_filter_halo_warmth\":$diffusionWarmth,")
            // [r102] 三层结构。六项全 1.0（原厂）时也照发 —— 不发和发 1.0 在引擎
            // 里是同一个结果（`resolve_family` 六项全 1 直接返回 base），多发这
            // 48 字节换来的是"参数表里没有沉默的键"，调试时不用猜这个值是默认
            // 还是被谁改过。
            append("\"diffusion_filter_core_intensity\":$diffusionCoreInt,")
            append("\"diffusion_filter_core_size\":$diffusionCoreSize,")
            append("\"diffusion_filter_halo_intensity\":$diffusionHaloInt,")
            append("\"diffusion_filter_halo_size\":$diffusionHaloSize,")
            append("\"diffusion_filter_bloom_intensity\":$diffusionBloomInt,")
            append("\"diffusion_filter_bloom_size\":$diffusionBloomSize,")
        }
        // [r99] 星芒
        append("\"star_filter_active\":$starActive,")
        if (starActive) {
            append("\"star_filter_strength\":$starStrength,")
            append("\"star_filter_length\":$starLength,")
        }
        // [r33] 对比度蒙版插在这里（PRINT 层，紧挨其它印相参数）。关掉时把两个档数也
        // 一起清零：引擎在 active=false 时本来就跳过整个节点，但留着旧档数会让下次
        // 打开时"一开就跳回上次的强度"，看起来像开关自己动了。
        append("\"contrast_mask_active\":$cmActive,")
        append("\"contrast_mask_highlights\":${if (cmActive) cmHighlights else 0f},")
        append("\"contrast_mask_shadows\":${if (cmActive) cmShadows else 0f},")
        append("\"contrast_mask_core\":$cmCore,")
        append("\"contrast_mask_scale\":$cmScale")
        // （r18 起「原色」不再改写 c/m/y 中性滤片 —— digest() 会把它们改回去，
        //   偏移量已经并进上面的 m/y_filter_shift。）
        // 片边（引擎真实 overscan）：开启时把格式/模式/seed/雾/漏光/片门/齿孔/载体交给引擎
        // forceNoOverscan 只由分级自救写入：卡死重试时临时按"无片边"下发，不改用户的开关状态。
        if (overscanActive && !forceNoOverscan) {
            val osFormat = if (pairActive) "135_half" else overscanFormat
            append(",\"overscan_active\":true,\"overscan_format\":\"$osFormat\",\"overscan_mode\":\"$overscanMode\",")
            // 半格组：输入已经是两格（左 18 + 1 mm + 右 18），引擎按 pair 切两扇门
            if (pairActive) append("\"overscan_pair\":true,")
            append("\"overscan_camera_seed\":$overscanCameraSeed,\"overscan_frame_seed\":$overscanFrameSeed,")
            append("\"overscan_fog\":$overscanFog,\"overscan_leaks\":$overscanLeaks,")
            // [r171.9.21] 漏光的两组。贴孔亮边是孔壁那道光的倍数（1 = 实测），
            // 全片柔晕是整条片的薄雾（0 = 关）。都必须在片边开着时显式下发。
            append("\"overscan_perf_glow\":$osPerfGlow,\"overscan_perf_spread\":$osPerfSpread,")
            append("\"overscan_halo\":$osHalo,")
            append("\"overscan_debris\":$osDebris,\"overscan_debris_size\":$osDebrisSize,")
            append("\"overscan_debris_strength\":$osDebrisStrength,\"overscan_debris_fiber\":$osDebrisFiber,")
            append("\"overscan_debris_scratches\":$osDebrisScratch,")
            append("\"overscan_leak_kind\":\"$overscanLeakKind\",")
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
            // [r96] 电影负片不印厂标边码：摄影机负片出厂时片基上就没有那些字
            // （上游 API-SPEC §24 的结论也是 "Nothing is printed on them"）。
            // 不拦住的话 edgeGauge 会把 cine 画幅当 120 处理，印出 120 的型号。
            val edgeTxt = if (overscanEdgeText && !forceNoEdgeText && !isCineFormat(overscanFormat))
                edgeTextFor(filmVariant, edgeGauge(overscanFormat)) else ""
            Diagnostics.log("render", "EDGE fmt=$overscanFormat gauge=${edgeGauge(overscanFormat)} " +
                "text=\"$edgeTxt\" len=${edgeTxt.length} date=${dateBack.active}/${dateBack.style}/${dateBack.placement} " +
                "src=${sourceW}x$sourceH forceNoText=$forceNoEdgeText")
            append("\"overscan_edge_text\":\"$edgeTxt\"")
            // 开源要求「先裁到片门」(crop the picture to the gate first)：照片画幅必须等于所选门幅
            // 的长/短比，否则引擎拒绝。这里按所选格式自动居中裁到门幅（geometry crop 渲染链先于片边）。
            // geometry_crop 是粘性的：delta 不传会残留上一次的裁切，故每次都显式写全图或门幅裁切。
            var cw = 1.0; var ch = 1.0
            val w = sourceW.toDouble(); val h = sourceH.toDouble()
            // 裁剪窗的左上角（engine 的 geometry_crop_x/y 是左上角，不是中心）
            var cx = 0.0; var cy = 0.0
            if (w > 0 && h > 0) {
                // 底窗：该门幅在源图里能放下的最大窗口（以前只有这一个，永远居中）
                // 半格组要把整条 37×24 都当成"门"，否则引擎只看到一格
                val (bw, bh) = osBaseCrop(w, h, if (pairActive) "135_half_pair" else overscanFormat)
                // 取景页定的放大与位置。窗按倍率收，中心夹在放得下的范围里
                val z = osZoom.toDouble().coerceIn(1.0, 8.0)
                cw = (bw / z).coerceIn(0.05, 1.0)
                ch = (bh / z).coerceIn(0.05, 1.0)
                val ccx = osCropCx.toDouble().coerceIn(cw / 2.0, 1.0 - cw / 2.0)
                val ccy = osCropCy.toDouble().coerceIn(ch / 2.0, 1.0 - ch / 2.0)
                cx = ccx - cw / 2.0
                cy = ccy - ch / 2.0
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
            // 取景页介入后，这个角由用户定的中心推出来（见上），不再固定居中。
            // [r40.1] 下发到引擎的裁剪必须能一眼看到：片边是全尺寸导出里唯一一处
            // 会改变"帧"尺寸的地方，而帧尺寸又决定画布（长边 = 帧宽 + 两边留白）。
            // 以前这行只走 android Log.i，诊断日志里看不到，出问题只能猜。
            Diagnostics.log("render", "OVSCROP fmt=$overscanFormat src=${sourceW}x$sourceH " +
                "crop=${"%.4f".format(cw)}x${"%.4f".format(ch)} origin=${"%.4f".format(cx)},${"%.4f".format(cy)} " +
                "→ 帧约 ${(cw * sourceW).toInt()}x${(ch * sourceH).toInt()}")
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
            val c = computeCrop(sourceW.toDouble(), sourceH.toDouble(), cropRatioIdx,
                rotationDeg.toDouble(), quarterTurns, cameraCrop)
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
            val yFull = d0?.get(0) ?: cal.get(java.util.Calendar.YEAR)
            val mm = d0?.get(1) ?: (cal.get(java.util.Calendar.MONTH) + 1)
            val dd = d0?.get(2) ?: cal.get(java.util.Calendar.DAY_OF_MONTH)
            // [r171.9.21] 格式由用户选（年-月-日 / 月-日-年 / 四位年 / 带时分 / 时分秒…）。
            // 时间取此刻（EXIF 只给到日期）；不选时间的格式里这几个值不参与排版。
            val dateTxt = dateBackText(
                dateBack.fmt, yFull, mm, dd,
                cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE),
                cal.get(java.util.Calendar.SECOND)
            )
            // data 面印拍摄数据，lcd/dots 面印日期（RFC-031/033）
            // [r19] 没有 EXIF 的照片选 DATA 面，引擎会收到一个空串 —— 画面上什么都不出来，
            // 看起来就是"这个选项坏了"。这种时候退回日期字：印得出东西，也不会误导。
            val useData = dateBack.style == "data" && photoDataLine.isNotBlank()
            val styleOut = if (useData) "data" else if (dateBack.style == "data") "lcd" else dateBack.style
            val txt = if (useData) photoDataLine else dateTxt
            append(",\"date_imprint_style\":\"$styleOut\",")
            append("\"date_imprint_text\":\"${jsonEsc(txt)}\",")
            // placement：frame=画面内四角，rebate=齿孔间（135）/片边（120）。
            // 引擎在 120 的无片边情况下会直接 return：那行本来就没地方印。
            append("\"date_imprint_placement\":\"${dateBack.placement}\",")
            append("\"date_imprint_corner\":\"${dateBack.corner}\",")
            append("\"date_imprint_size\":${dateBack.size},\"date_imprint_ev\":${dateBack.ev},")
            // [r171.9.21] 字间距（倍数）。1 = 该字面原本的间距，所以老配方不变。
            append("\"date_imprint_tracking\":${dateBack.tracking},")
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
        //
        // [r93] 黑白相纸多一层「号数」：Multigrade 的每一号对应一组 m/y 滤片 + 一个
        // 印相曝光量（见 [MULTIGRADE]）。号数表里的 print_exposure 是"把中灰钉住"的
        // 补偿量，所以它和用户自己的 print_exposure **相乘** —— 用户调亮调暗仍然有效，
        // 不至于每换一号就自己跳回去。
        val mg = if (bwPaperActive) MULTIGRADE[bwGrade] else null
        append(",\"print_exposure\":${printExposure * (mg?.exposure ?: 1f)},")
        if (mg != null) {
            // 黑白相纸不在 neutral_print_filters.json 里（那张表是彩扩的配平），
            // 所以 digest() 不会改写这三个值，可以放心直接下发。
            append("\"c_filter_neutral\":0.0,")
            append("\"m_filter_neutral\":${mg.magenta},")
            append("\"y_filter_neutral\":${mg.yellow},")
        }
        // [r18] 滤片位移 = 用户自己的位移 + 「原色」的模式偏移（见 FILM_CAST_CC）。
        append(filterShiftDelta(filmVariant, filmTrueColor, mFilterShift, yFilterShift))
        append(",")
        append("\"preflash_exposure\":${preflashExposure}")
        // —— 直扫底片（r11 第 4 批）——
        // 上游的 No Print Profile：不走印相纸那一段，直接把冲好的底片当被摄物看
        // （负片带橙色片基 mask，反转片就是正像）。引擎里 print_stock 照旧保留有效值
        // —— 它只是被跳过，不是被清空，所以关掉开关立刻回到原来那张相纸。
        // 必须每帧显式下发：apply_delta 只写出现过的键（同 overscan / date_imprint）。
        append(",\"scan_film\":$effectiveScan")
        // r171.9：并入宽容度建议（引擎算出的 params_delta）。去掉外层大括号，
        // 把里面的键直接拼进本帧 delta；用一次就清，不让它悄悄影响后续冲洗。
        latitudeDeltaRef.get()?.let { ld ->
            val inner = ld.trim().removePrefix("{").removeSuffix("{").removeSuffix("}").trim()
            if (inner.isNotBlank()) { append(","); append(inner) }
        }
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

    // 解码曲线（场景侧，胶片之前）与"本张已经应用过的那一份"。
    // [r49.3] 声明放在这里（而不是 UI 附近的 1500 行）是有原因的：recipeSnapshot() /
    // applyRecipe() 是局部函数，只能引用在它们**之前**声明的局部变量，而解码曲线现在是
    // 配方的一部分（见下）。
    var sceneCurve by remember { mutableStateOf(SceneCurve.Cfg()) }
    var sceneApplied by remember { mutableStateOf(SceneCurve.Cfg()) }
    // 重算计数：滑杆松手 / 应用配方 / 重置 都会 +1，由下面的 effect 用原片重跑一遍。
    var sceneTick by remember { mutableIntStateOf(0) }

    // ===== [r105] 配方登记表 =====
    //
    // 「哪些变量算配方」以前只存在于 recipeSnapshot / applyRecipe 那两段手写代码里，
    // 每加一个功能就多一次漏项的机会 —— 实际已经漏了四次（r33 trueColor、r49 diActive、
    // r49.3 解码曲线、r100 黑白号数）。现在改成一张表：每个配方字段在这里恰好出现
    // 一次，快照的写与读都由表驱动，加字段 = 加一行。原理见 RecipeSpec.kt。
    //
    // [r105] 顺带补进两处**既有的漏项**（它们一直影响出片，只是没人注意到配方里没有）：
    //   · pairActive —— 半格组。它决定片边下发 135_half 与 overscan_pair；存了片边却
    //     没存它，套回配方后半格组丢失，片门按 135 单格裁，画面比例直接变了。
    //   · osZoom / osCropCx / osCropCy —— 片门取景窗。它决定最终裁的是底片哪一块，
    //     和"用哪个门幅"同属拍摄决策，以前只活在会话里。
    // 两项都是缺键保持当前值，旧配方套上来不会凭空改掉它们。
    //
    // 表里同一行的键名必须唯一：重复会被后一项静默覆盖，症状是"加了字段但不生效"。
    // 启动时跑一次 RECIPE.audit()，有问题写进诊断日志。
    val RECIPE = remember {
        RTable(
            listOf(
                // ---- 片基与配光 ----
                rStr("film", { filmVariant }, { filmVariant = it }),
                rStr("print", { printVariant }, { printVariant = it }),
                // 号数是 MULTIGRADE 的**键**（字符串），不是序号；非法值直接忽略
                rStr("bwGrade", { bwGrade }, { if (it in MULTIGRADE) bwGrade = it }),
                rInt("formatIdx", { formatIdx }, { formatIdx = it }),
                rFlt("ev", { exposureEv }, { exposureEv = it }),
                // [r19] 色彩模式必须在配方里，否则存"原色"套回来变"校色"
                rBool("trueColor", { filmTrueColor }, { filmTrueColor = it }),

                // ---- 胶片细节 ----
                rFlt("halation", { halationAmount }, { halationAmount = it }),
                rFlt("grain", { grainAmount }, { grainAmount = it }),
                rFlt("grainSize", { grainSize }, { grainSize = it }),
                rFlt("grainSoft", { grainSoft }, { grainSoft = it }),
                rBool("antihalation", { antihalationRemoved }, { antihalationRemoved = it }),
                rFlt("glareAmount", { glareAmount }, { glareAmount = it }),
                rFlt("dirCouplersAmount", { dirCouplersAmount }, { dirCouplersAmount = it }),
                rFlt("halationScatter", { halationScatter }, { halationScatter = it }),
                rFlt("densityGamma", { densityGamma }, { densityGamma = it }),

                // ---- 柔光镜（含 r102 的三层结构）----
                rBool("diffActive", { diffusionActive }, { diffusionActive = it }),
                rStr("diffFamily", { diffusionFamily }, { diffusionFamily = it }),
                rFlt("diffStrength", { diffusionStrength }, { diffusionStrength = it }),
                rFlt("diffWarmth", { diffusionWarmth }, { diffusionWarmth = it }),
                rFlt("diffScale", { diffusionScale }, { diffusionScale = it }),
                rFlt("diffCoreInt", { diffusionCoreInt }, { diffusionCoreInt = it }),
                rFlt("diffCoreSize", { diffusionCoreSize }, { diffusionCoreSize = it }),
                rFlt("diffHaloInt", { diffusionHaloInt }, { diffusionHaloInt = it }),
                rFlt("diffHaloSize", { diffusionHaloSize }, { diffusionHaloSize = it }),
                rFlt("diffBloomInt", { diffusionBloomInt }, { diffusionBloomInt = it }),
                rFlt("diffBloomSize", { diffusionBloomSize }, { diffusionBloomSize = it }),

                // ---- 星芒 ----
                rBool("starActive", { starActive }, { starActive = it }),
                rFlt("starStrength", { starStrength }, { starStrength = it }),
                rFlt("starLength", { starLength }, { starLength = it }),

                // ---- 分区印相（对比度蒙版）----
                rBool("cmActive", { cmActive }, { cmActive = it }),
                rFlt("cmHi", { cmHighlights }, { cmHighlights = it }),
                rFlt("cmSh", { cmShadows }, { cmShadows = it }),
                rFlt("cmCore", { cmCore }, { cmCore = it }),
                rFlt("cmScale", { cmScale }, { cmScale = it }),

                // ---- 暗房放大机 ----
                rFlt("printExposure", { printExposure }, { printExposure = it }),
                rFlt("yShift", { yFilterShift }, { yFilterShift = it }),
                rFlt("mShift", { mFilterShift }, { mFilterShift = it }),
                rFlt("preflash", { preflashExposure }, { preflashExposure = it }),

                // ---- 相机侧 ----
                rStr("cameraFilter", { cameraFilter }, { cameraFilter = it }),
                rStr("aeMethod", { autoExposureMethod }, { autoExposureMethod = it }),
                rFlt("lensBlur", { lensBlurUm }, { lensBlurUm = it }),

                // ---- 几何 ----
                rFlt("rotation", { rotationDeg }, { rotationDeg = it }),
                rInt("turns", { quarterTurns }, { quarterTurns = it }),
                rBool("flipH", { flipH }, { flipH = it }),
                rBool("flipV", { flipV }, { flipV = it }),
                rInt("cropRatio", { cropRatioIdx }, { cropRatioIdx = it }),

                // ---- 片边 ----
                rBool("osActive", { overscanActive }, { overscanActive = it }),
                rStr("osFormat", { overscanFormat }, { overscanFormat = it }),
                rStr("osMode", { overscanMode }, { overscanMode = it }),
                rFlt("osFog", { overscanFog }, { overscanFog = it }),
                rFlt("osLeaks", { overscanLeaks }, { overscanLeaks = it }),
                rFlt("osPerfGlow", { osPerfGlow }, { osPerfGlow = it }),
                rFlt("osPerfSpread", { osPerfSpread }, { osPerfSpread = it }),
                rFlt("osHalo", { osHalo }, { osHalo = it }),
                rFlt("osDebris", { osDebris }, { osDebris = it }),
                rFlt("osDebrisSize", { osDebrisSize }, { osDebrisSize = it }),
                rFlt("osDebrisStrength", { osDebrisStrength }, { osDebrisStrength = it }),
                rFlt("osDebrisFiber", { osDebrisFiber }, { osDebrisFiber = it }),
                rFlt("osDebrisScratch", { osDebrisScratch }, { osDebrisScratch = it }),
                rStr("osLeakKind", { overscanLeakKind }, { overscanLeakKind = it }),
                rStr("osGate", { overscanGate }, { overscanGate = it }),
                rStr("osHoles", { overscanHoles }, { overscanHoles = it }),
                rStr("osCarrier", { overscanCarrier }, { overscanCarrier = it }),
                rBool("osEdgeText", { overscanEdgeText }, { overscanEdgeText = it }),
                rInt("osCameraSeed", { overscanCameraSeed }, { overscanCameraSeed = it }),
                rInt("osFrameSeed", { overscanFrameSeed }, { overscanFrameSeed = it }),
                rFlt("osFNumber", { overscanFNumber }, { overscanFNumber = it }),
                rInt("osFrameNumber", { overscanFrameNumber }, { overscanFrameNumber = it }),
                // [r105] 半格组：与片边同属"这一卷是怎么装的"，必须一起存
                rBool("pairActive", { pairActive }, { pairActive = it }),
                // [r105] 片门取景窗：裁的是底片哪一块
                rFlt("osZoom", { osZoom }, { osZoom = it }),
                rFlt("osCropCx", { osCropCx }, { osCropCx = it }),
                rFlt("osCropCy", { osCropCy }, { osCropCy = it }),

                // ---- 日期后背 ----
                rBool("dateActive", { dateBack.active }, { dateBack = dateBack.copy(active = it) }),
                rStr("dateStyle", { dateBack.style }, { dateBack = dateBack.copy(style = it) }),
                rStr("datePlacement", { dateBack.placement }, { dateBack = dateBack.copy(placement = it) }),
                rStr("dateCorner", { dateBack.corner }, { dateBack = dateBack.copy(corner = it) }),
                rFlt("dateSize", { dateBack.size }, { dateBack = dateBack.copy(size = it) }),
                rFlt("dateEv", { dateBack.ev }, { dateBack = dateBack.copy(ev = it) }),
                rStr("dateFmt", { dateBack.fmt }, { dateBack = dateBack.copy(fmt = it) }),
                rFlt("dateTracking", { dateBack.tracking }, { dateBack = dateBack.copy(tracking = it) }),
                rFlt("dateInsetX", { dateInsetX }, { dateInsetX = it }),
                rFlt("dateInsetY", { dateInsetY }, { dateInsetY = it }),

                // ---- 输出模式 ----
                rBool("scanFilm", { scanFilm }, { scanFilm = it }),
                rBool("autoScanPositive", { autoScanPositive }, { autoScanPositive = it }),
                // [r49] 数字中间片是配方的一部分：不存的话同一份配方两次出片不同
                rBool("diActive", { diActive }, { diActive = it }),

                // ---- 调色 ----
                // Layer2.Cfg 自己有一套 JSON，整段写、整段读（缺键 = 没有调色）
                rJson(
                    "tone",
                    write = { o -> o.put("tone", tone.toJson()) },
                    read = { o -> tone = Layer2.Cfg.fromJson(o.optJSONObject("tone")) },
                ),
                // [r49.3] 解码曲线（场景侧塑形）。旧配方没有这三个键 → 全部取 0，
                // 语义正好是"没有这条曲线"，不会把当前曲线强加给旧配方。所以用 rFlt0。
                rFlt0("sceneEv", get = { sceneCurve.ev }, set = { sceneCurve = sceneCurve.copy(ev = it) }),
                rFlt0("sceneShadow", get = { sceneCurve.shadow }, set = { sceneCurve = sceneCurve.copy(shadow = it) }),
                rFlt0("sceneHighlight", get = { sceneCurve.highlight }, set = { sceneCurve = sceneCurve.copy(highlight = it) }),
            )
        )
    }
    // 重复键自检只能在启动时看到一次（它不会自己好），所以只跑一次、写进诊断日志。
    // 它只读状态、不写回任何变量，所以跑在启动路径上是安全的。
    LaunchedEffect(Unit) {
        RECIPE.audit()?.let { Diagnostics.log("recipe", "配方表自检失败：$it") }
    }

    // ===== 配方快照（r11 第 0 批）=====
    // 存**完整**快照，不是差异。引擎 apply_delta 只写「出现过」的键，若只存用户
    // 改过的字段，应用配方时上一套的片边 / 日期会残留下来 —— r1 那个「片边关不掉、
    // 必须杀进程」就是同一机制。所以这里把全部状态都写进去，应用时全量下发。
    // [r105] 快照的写与读现在都走 RECIPE 表（见上）。
    // 原先是 70 行手写 `o.put("键", 变量)`，与 applyRecipe 里另外 65 行手写赋值
    // 各成一套，加字段必然漏一处 —— 已经漏了四次。现在这里只剩一行。
    fun recipeSnapshot(): String = RECIPE.snapshot()


    /** 应用快照。缺的键保持当前值（旧配方向前兼容），改完触发一次渲染。 */
    fun applyRecipe(json: String): Boolean {
        val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return false
        // 场景曲线要在读之前记下：表驱动的读取就地改 sceneCurve，读完就比不出来了。
        // 它变了必须用原片重算一遍（它是送进胶片之前的像素，不是渲染参数）。
        val sceneBefore = sceneCurve

        // [r105] 65 行赋值全部交给表。以前这里和 recipeSnapshot 各写一遍，
        // 加字段漏一处就静默失效 —— trueColor / diActive / bwGrade 都是这么漏的。
        RECIPE.apply(o)

        // ---- 跨字段收尾 ----
        // 这些不是单个字段的属性，塞进表里的 setter 会让"一行的意思"变得不唯一，
        // 所以统一在这里做。
        // 画幅表在老版本里更短，旧配方带进来的下标可能越界
        formatIdx = formatIdx.coerceIn(0, FORMATS.lastIndex)
        // [r38] 手改过的配方 JSON 可能带进 0 这种非法反差
        densityGamma = densityGamma.coerceIn(0.2f, 4f)
        // 两条互斥：配方本身可能来自更老的版本（没有 diActive），此刻若 scanFilm 为真，
        // DI 必须让位，否则 UI 上会同时"亮"着两个开关。
        if (scanFilm) diActive = false
        // 新配方不继承"分级自救"留下的临时省略状态
        forceNoOverscan = false; forceNoEdgeText = false

        renderTick++
        thumbReq++
        // 场景侧变了必须重算一次
        if (sceneCurve != sceneBefore) sceneTick++
        return true
    }

    // ===== [r94] 撤销 / 重做 =====
    //
    // 存的单位是**完整配方快照**，不是差异。理由和 applyRecipe 一样：引擎的 apply_delta
    // 只写出现过的键，差异一旦漏一个键（片边、日期后背、DI 都踩过），"撤销"就会留下
    // 上一套的残留 —— 那比不能撤销更糟。
    //
    // 栈的语义：`undoStack.last()` 永远是"现在这个状态"。改动后压入新状态；
    // 撤销就是把栈顶推到 redo、恢复新的栈顶。
    val undoStack = remember { mutableStateListOf<String>() }
    val redoStack = remember { mutableStateListOf<String>() }
    // 应用快照本身不是一次"改动"：不屏蔽的话，按一下撤销，刚撤掉的那步会被渲染 effect
    // 当成一次新编辑又压回来，栈原地打转。用 LongArray 而不是 mutableStateOf，
    // 是为了让 effect 里的协程读到最新值 —— 这个值不驱动界面，不该引起重组。
    val histSilentUntil = remember { longArrayOf(0L) }

    fun pushHistory() {
        val s = recipeSnapshot()
        // 同一份状态被提交两次（重渲染、换相纸后自动带出胶片等）只算一步
        if (undoStack.lastOrNull() == s) return
        undoStack.add(s)
        // 80 步够用：一次冲洗最多也就调十几下，留太多只会在切照片时占内存
        if (undoStack.size > 80) undoStack.removeAt(0)
        redoStack.clear()
    }

    fun undoOnce(): Boolean {
        if (undoStack.size < 2) return false
        redoStack.add(undoStack.removeAt(undoStack.lastIndex))
        histSilentUntil[0] = System.currentTimeMillis() + 600
        applyRecipe(undoStack.last())
        renderTick++
        return true
    }

    fun redoOnce(): Boolean {
        val s = redoStack.lastOrNull() ?: return false
        redoStack.removeAt(redoStack.lastIndex)
        undoStack.add(s)
        histSilentUntil[0] = System.currentTimeMillis() + 600
        applyRecipe(s)
        renderTick++
        return true
    }

    // 基线：进来时那套参数。没有它，第一次撤销会无处可去。
    LaunchedEffect(Unit) { pushHistory() }

    // 撤销要"有上一份"才成立（栈里只剩当前这一份时，按了也是原地不动）；
    // 重做只要 redo 栈非空就行。
    val canUndo = undoStack.size >= 2
    val canRedo = redoStack.isNotEmpty()

    // ===== [r19] 重置：把"调整"一次清干净 =====
    //
    // 旧版这个 ↺ 只复位曝光/颗粒/光晕/防光晕/画幅 5 项，裁剪、拉直、翻转、片边、日期、
    // 暗房、相机、色彩模式全都留在原地 —— 按了"重置"画面还是歪的、还带片边，
    // 就是个半残的按钮（用户这次点名要清掉这类"摆设"）。
    //
    // 现在复位所有可调项，只保留「选的是哪支胶片、哪张相纸」：那是"看哪一卷"，
    // 不是"怎么调"。因为一下清掉的东西比原来多得多，改成先确认再执行（见右下角动作表）。
    fun resetAllAdjustments(commit: Boolean = true) {
        exposureEv = 0f; halationAmount = 1f; grainAmount = 1f; antihalationRemoved = false
        // [r171.9.24] 颗粒的两个新轴（大小/柔和度）以前漏了复位 —— 「重置」之后
        // 颗粒粗细还留着上一张的设定，看起来像没重置干净。
        grainSize = 1f; grainSoft = 1f
        formatIdx = 2
        rotationDeg = 0f; quarterTurns = 0; flipH = false; flipV = false; cropRatioIdx = 0
        cameraCrop = null
        printExposure = 1f; yFilterShift = 0f; mFilterShift = 0f; preflashExposure = 0f
        glareAmount = 1f; dirCouplersAmount = 1f; halationScatter = 1f
        diffusionActive = false; diffusionFamily = "black_pro_mist"
        diffusionStrength = 1f; diffusionWarmth = 0f; diffusionScale = 1f
        diffusionCoreInt = 1f; diffusionCoreSize = 1f
        diffusionHaloInt = 1f; diffusionHaloSize = 1f
        diffusionBloomInt = 1f; diffusionBloomSize = 1f
        starActive = false; starStrength = 0.6f; starLength = 1f
        densityGamma = 1f
        // [r33] 分区印相（对比度蒙版）也复位
        cmActive = false; cmHighlights = 0f; cmShadows = 0f; cmCore = 1f; cmScale = 0.03f
        cameraFilter = ""; autoExposureMethod = "center_weighted"; lensBlurUm = 0f
        overscanActive = false; overscanFog = 1f; overscanLeaks = 0f; overscanLeakKind = "auto"
        overscanGate = "auto"; overscanHoles = "white"; overscanCarrier = "none"
        overscanEdgeText = true; overscanFNumber = 0f; overscanFrameNumber = 0
        // [r171.9.21 / .22] 漏光的两组与磨损五轴。漏了它们，「重置」之后片边里的
        // 亮边/柔晕/尘粒还是上一张的样子 —— 那是最像"没重置"的一处。
        osPerfGlow = 1f; osPerfSpread = 1f; osHalo = 0f
        osDebris = 0f; osDebrisSize = 1f; osDebrisStrength = 1f
        osDebrisFiber = 0.5f; osDebrisScratch = 0f
        // 半格组/叠片的取景窗也回中：它们是"这张片怎么裁"，不是"看哪一卷"
        pairActive = false; osCropCx = 0.5f; osCropCy = 0.5f; osZoom = 1f
        bwGrade = BW_GRADE_DEFAULT
        latitudeOn = false
        dateBack = DateBackCfg(); dateInsetX = 3f; dateInsetY = 2.4f
        scanFilm = false; autoScanPositive = false; filmTrueColor = false
        diActive = false
        // [r49.3] 解码曲线也要复位：它是"场景侧"的塑形，留在原地就不是出厂状态了
        val sceneWas = !sceneCurve.isIdentity
        sceneCurve = SceneCurve.Cfg()
        if (sceneWas && commit) sceneTick++
        // [r33] 调色也一起复位 —— 「重置」是"回到出厂"，留着一套曲线和暗角在画面里，
        // 用户会以为重置坏了（r30 那次已经踩过一次同类问题）。
        tone = Layer2.Cfg()
        colorHintMute[0] = true
        forceNoOverscan = false; forceNoEdgeText = false
        // [r171.9.38] 恢复默认参数要连 FotoFilm 一起清（之前漏了它，界面上看就是"没用"）。
        // 胶片与介质跟 Deyva 一样保留 —— 那是"看哪一卷"，不是"怎么调"。
        val fk = fotuCfg.filmId; val fm = fotuCfg.mediumId
        fotuCfg = FotufilmCfg(filmId = fk, mediumId = fm)
        animScope.launch { scaleAnim.snapTo(1f); panAnim.snapTo(Offset.Zero) }
        // [r171.9.24] commit=false 用于"导入新照片"：紧接着那次导入自己会出图，
        // 这里再推一格只会让引擎拿旧会话白跑一帧。
        if (commit) { renderTick++; thumbReq++ }
    }

    // 冷启动读一次配方列表（文件不存在就是空表）
    LaunchedEffect(engineKind) { recipes = RecipeStore.load(ctx, engineKind.id) }

    /** 从宽容度 JSON 里取一个数（够画卡片，不引入完整解析器）。 */
    fun latNum(json: String, key: String): Double? {
        val m = Regex("\"" + key + "\"\\s*:\\s*(-?[0-9.eE+-]+)").find(json) ?: return null
        return m.groupValues[1].toDoubleOrNull()
    }

    /**
     * r171.9.3：应用宽容度建议。映射渲染节点已从 Metal 移植到 Vulkan
     * （spk_scene_latitude.comp），引擎不再拒绝 scene_latitude_active，
     * 所以这里直接把 fit.params_delta 并入下一次渲染。
     */
    fun applyLatitudeSuggestion(json: String) {
        if (engine == null) { status = "宽容度：引擎未就绪"; return }
        val fitPart = json.substringAfter("\"fit\"", "").take(700)
        val dm = Regex("\"params_delta\"\\s*:\\s*(\\{.*?\\})").find(json)
        if (dm == null) {
            val valid = Regex("\"valid\"\\s*:\\s*(true|false)").find(fitPart)?.groupValues?.get(1)
            val issues = Regex("\"message\"\\s*:\\s*\"([^\"]+)\"").findAll(fitPart).map { it.groupValues[1] }.joinToString("；")
            status = if (valid == "false")
                "这张照片超出胶片可容纳范围，无法自动匹配（${issues.ifBlank { "见诊断日志" }}）"
            else "宽容度：引擎没有给出可提交的参数（见诊断日志）"
            return
        }
        latitudeDeltaRef.set(dm.groupValues[1])
        status = "已采用宽容度建议，正在重新冲洗"
        // 不再自动关开关：保留测量卡让用户能对比前后、重复应用。
        renderTick++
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
                mainRenderPendingAt = System.currentTimeMillis()
                setStep(1, false, true)
                stage.set("buildDelta")
                val delta = deltaSelfCheck(buildDelta())
                // r171.9.5：不能"用一次就清"！引擎的 apply_delta 只写 delta 里
                // 出现的键，后续帧若不带 scene_latitude_active:true，
                // 某条渲染路径会把 active 重置为 false（实测 120ms 后节点消失），
                // 画面又变回原样 —— 这就是"点按建议没反应"的真凶。
                // 改成持续并入，直到用户关闭开关或导入新照片。
                if (overscanActive) Diagnostics.log("render", "delta=${delta.take(600)}")
                // 串行化：与缩略图渲染互斥，避免并发抢占 Vulkan GPU
                if (!gate.tryLock(20, java.util.concurrent.TimeUnit.SECONDS)) {
                    Diagnostics.log("render", "闸门被卡死的旧渲染占用 20s，放弃本次")
                    stage.set("gate-blocked")
                } else {
                    try {
                        var st = System.currentTimeMillis()
                        stage.set("setParams")
                        // set_params 在 JNI 里是"失败就抛 RuntimeException"。以前这一句
                        // 没有 try：异常被最外层 catch 吞掉，这一帧直接不出图，界面停在
                        // 上一张 —— 数字中间片被引擎拒绝时，用户看到的就是"预览定格"。
                        // 现在把引擎原话留下来（会显示在预览上方的红条里）。
                        try {
                            val echo = eng.setParams(sess, delta)
                            // [r49.1] 回读校验（只记日志，不动行为）。
                            //
                            // 引擎的 apply_delta 只写 delta 里**出现过**的键，漏发一个
                            // 布尔，它就会安静地停在上一帧的状态上：overscan 关不掉、
                            // 日期去不掉、数字中间片关掉后画面一直灰 —— 三次都是这个
                            // 机制。这里拿 set_params 回显的整份 params 对一次账，只报
                            // 那几个"必须每帧显式下发"的开关，不一致就留一行日志。
                            // [r128] 这段解析的是整份 params（几十个键、几 KB），
                            // 而它要核对的只有下面四个布尔。以前每帧都解析一遍：
                            // live 预览一次 300ms 里它是纯开销。现在先用四个布尔
                            // 拼一个指纹（几微秒），指纹没变就不再解析。
                            // 校验强度一点没降 —— 只要这四个开关有任何一个是新的，
                            // 照样解析整份对账。
                            val flagPrint = "${diActive && !scanFilm}/$scanFilm/" +
                                "${overscanActive && !forceNoOverscan}/${dateBack.active}"
                            if (flagPrint != lastVerifiedFlags.get()) runCatching {
                                val p = org.json.JSONObject(echo).optJSONObject("params")
                                    ?: return@runCatching
                                val want = listOf(
                                    "digital_intermediate" to (diActive && !scanFilm),
                                    "scan_film" to scanFilm,
                                    "overscan_active" to (overscanActive && !forceNoOverscan),
                                    "date_imprint_active" to dateBack.active,
                                )
                                val bad = want.filter { (k, v) -> p.has(k) && p.optBoolean(k) != v }
                                if (bad.isNotEmpty()) Diagnostics.log("render",
                                    "参数回读不一致（引擎≠宿主）：" + bad.joinToString(" ") {
                                        "${it.first}=${p.optBoolean(it.first)}≠${it.second}"
                                    })
                                lastVerifiedFlags.set(flagPrint)
                            }
                        } catch (e: Exception) {
                            renderFail = "参数被引擎拒绝：${e.message?.take(160)}"
                            mainHandler.post { status = renderFail }
                            Diagnostics.log("render", "setParams 失败: ${e.message}")
                            throw e
                        }
                        Diagnostics.log("render", "  setParams ${System.currentTimeMillis() - st}ms")
                        st = System.currentTimeMillis()
                        stage.set("solve")
                        // [r128] solve("exposure") 是 60–70ms，以前每帧都跑。
                        // 但它只解"这张负片在这个相纸/放大机上该给多少光" ——
                        // 负片没变、相纸没变、滤色没变时，解出来的还是同一个数。
                        // 调颗粒、光晕、锐度、曲线、暗角这些都不该重解。
                        //
                        // 白名单是保守的：只有可能出现"曝光读数变了"的键才算。
                        // 列表之外的一律跳过 solve，沿用上一帧解出来的值。
                        val exposureKeys = listOf(
                            "\"film_stock\"", "\"exposure_compensation_ev\"", "\"auto_exposure\"",
                            "\"auto_exposure_method\"", "\"print_stock\"", "\"print_exposure\"",
                            "\"m_filter_shift\"", "\"y_filter_shift\"", "\"filter_shift_scale\"",
                            "\"preflash_exposure\"", "\"digital_intermediate\"", "\"scan_film\"",
                            "\"film_format_mm\"", "\"camera_filter\"",
                        )
                        val needSolve = solvedSession.get() != sess ||
                            exposureKeys.any { delta.contains(it) }
                        if (needSolve) {
                            try { eng.solve(sess, "exposure") } catch (e: Exception) { Diagnostics.log("render", "solve 异常: ${e.message}") }
                            solvedSession.set(sess)
                            Diagnostics.log("render", "  solve ${System.currentTimeMillis() - st}ms")
                        } else {
                            Diagnostics.log("render", "  solve 跳过（本次改动不影响曝光）")
                        }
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
                        var frame: Frame16? = null
                        val prevDelta = lastRenderedDelta.get()
                        // 数字中间片不走 reprint：它的"印相"换成了底片扫描，输出本来就
                        // 与相纸无关。走缓存重印会让相纸选择看着像"没反应"，也可能
                        // 复用到没有 DI 常数的旧管线 —— 宁可多花一次完整渲染。
                        val diOn = delta.contains("\"digital_intermediate\":true")
                        if (!diOn && prevDelta != null && onlyPrintLayerChanged(prevDelta, delta)) {
                            stage.set("reprint")
                            val tRp = System.currentTimeMillis()
                            frame = eng.reprintFrame(sess, "live")
                            if (frame != null) {
                                Diagnostics.log("render", "  reprint 命中（只改 PRINT 层，免重冲）${System.currentTimeMillis() - tRp}ms")
                            } else {
                                Diagnostics.log("render", "  reprint 未命中，回退完整渲染")
                            }
                        }
                        if (frame == null) {
                            stage.set("renderToBitmap")
                            frame = eng.renderFrame(sess, "live")
                        }
                        val tb = System.currentTimeMillis()
                        // [r49] 数字中间片吐出来的是 Cineon 码值，不是画面。先过 DI 视图
                        // （解码 → 亮度 shoulder → path to white → sRGB），与 macOS 画布
                        // 同一套常数（DiView / CineonLUT.swift）。不过这一层的话，白点只到
                        // 171/255、中灰 117/255 —— 那就是"开 DI 以后整张图又灰又闷"。
                        val rawBmp = frame?.toBitmap()
                        // 条件必须和引擎那边完全一致（`di_active_ = digital_intermediate
                        // && !scan_film`）：直扫底片时出的已经是"被扫描的底片画面"，
                        // 不是 Cineon 码值，再套一遍 DI 视图就又灰一层。
                        val diView = diActive && !effectiveScan
                        val b0 = if (rawBmp != null && diView) {
                            val viewed = DiView.apply(rawBmp)
                            if (viewed !== rawBmp) rawBmp.recycle()
                            viewed
                        } else rawBmp
                        // r169：工作空间色域 → sRGB 显示变换（和 DI 视图同一位置）。
                        val b = if (b0 != null && GamutProof.needsProof(canvasGamut)) {
                            val proofed = GamutProof.toDisplay(b0, canvasGamut)
                            if (proofed !== b0) b0.recycle()
                            proofed
                        } else b0
                        Diagnostics.log("render", "    bitmap ${System.currentTimeMillis() - tb}ms")
                        result = b
                        // 失败时把引擎自己的话留下：`spk_last_error` 里写着哪个节点、
                        // 哪个 kernel 出的问题（例如 "Vulkan kernel not ported: …"）。
                        if (b == null) {
                            val why = runCatching { eng.lastError() }.getOrNull().orEmpty()
                            renderFail = "冲洗失败：${why.ifBlank { "引擎没有给出原因" }}"
                            mainHandler.post { status = renderFail }
                            Diagnostics.log("render", "渲染返回空帧 ${why.take(200)}")
                        } else renderFail = null
                        // [r37] 原帧的 16 bit 也留着：调色必须在它上面做，降到 8 bit 再
                        // 拉曲线就会空出色阶（见 Layer2.apply16 的注释）。渲染失败时清空，
                        // 免得拿上一张图的 16 bit 去套这一张的 8 bit。
                        // [r49] DI 例外：16 bit 里是 Cineon 码值，而 base 已经过 DI 视图，
                        // 两者不在同一个空间，套上去颜色会整体错 —— 这时一律走 8 bit。
                        renderRaw = if (b != null && !diView) frame else null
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
                    // r171.9：场景宽容度测量。和 overscan 诊断同位置（session 还有效），
                    // 只测不渲；失败只留状态不炸渲染。
                    if (latitudeOn && sess != 0L) {
                        try {
                            val js = eng.sceneLatitude(sess, null)
                            if (js.startsWith("{") && !js.contains("\"error\"")) {
                                latitudeJson = js
                            } else {
                                Diagnostics.log("latitude", "测量失败：$js")
                            }
                        } catch (e: Exception) {
                            Diagnostics.log("latitude", "测量异常：${e.message}")
                        }
                    }
                    setStep(2, true, false); setStep(3, true, false)
                }
            } catch (e: Exception) {
                Diagnostics.log("render", "异常: ${e.message} lastError=${runCatching { eng.lastError() }.getOrNull()}")
            } finally {
                mainRenderPending = false
                // 没出图就一定要把「进行中」的步骤清掉。以前只在成功路径上写 done，
                // 失败时那一步一直 active，顶栏就停在「冲洗中 · 印放」不动了 ——
                // 看上去像卡死，其实是早就失败了。只在失败时清，避免盖掉下一次渲染的 active。
                if (result == null) mainHandler.post { progress = progress.map { it.copy(active = false) } }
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
        // 新引擎持有整个 VkDevice + 缓冲池。除了「接管成功」那一条路，其余出口
        // （init 失败、重新 open 失败、异常）都必须把它销毁 —— 否则每自愈失败
        // 一次就漏掉一整套显存，而自愈是会被反复触发的。
        var neToFree: SpektraEngine? = null
        try {
            val ne = SpektraEngine(ctx).also { neToFree = it }
            if (ne.initError != null) {
                Diagnostics.log("heal", "新引擎创建失败：${ne.initError}"); engineError = "引擎重建失败：${ne.initError}"; return
            }
            val s = if (photoIsRaw && srcUri != null) {
                // RAW 的 photoData 只是长边 1600 的预览小图，按它重开等于把整条
                // 导出链降到 1600。所以先按原 Uri 重新解码、直开；只有重解码也
                // 失败时才退回小图 —— 界面能回来比分辨率重要。
                val again = importRaw(ctx, srcUri!!, ne)
                if (again != null) {
                    Diagnostics.log("heal", "RAW 已按原图重解码直开 ${again.session.width}x${again.session.height}")
                    again.session.session
                } else {
                    Diagnostics.log("heal", "RAW 重解码失败，退回预览小图 ${px.second}x${px.third}")
                    ne.open(px.first, px.second, px.third, 3, "{\"preview_long_edge\":1280}")
                }
            } else {
                ne.open(px.first, px.second, px.third, 3, "{\"preview_long_edge\":1280}")
            }
            if (s == 0L) { Diagnostics.log("heal", "重新打开图片失败：${ne.lastError()}"); return }
            // 设备已丢失的旧引擎放后台守护线程释放：不再占着整套 VkDevice/显存池，
            // 又不会因卡死的旧 session 阻塞这次自愈。
            val old = engine
            engine = ne
            neToFree = null
            if (old != null) Thread {
                runCatching { old.destroy() }
                Diagnostics.log("heal", "旧引擎已释放")
            }.apply { isDaemon = true; name = "dv-old-engine-release" }.start()
            session = s
            renderGate = java.util.concurrent.locks.ReentrantLock()
            Diagnostics.log("heal", "自愈完成 ${System.currentTimeMillis() - t0}ms，会话已换新")
        } catch (t: Throwable) {
            Diagnostics.log("heal", "自愈异常：${t.message}")
        } finally {
            neToFree?.let { runCatching { it.destroy() } }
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
        // 数字中间片的首次渲染要在 CPU 上扫一遍中性楔（561 档 × 全光谱），比普通
        // 印相多建一批常数；12 s 对它偏紧，超时会被当成"卡死"取消，画面停在上一帧 ——
        // 用户看到的正是"开了 DI 以后预览定格"。给它 30 s。
        val b0 = doRender(eng0, sess0, reason, if (diActive) 30000L else 12000L)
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
                status = "当前片幅下边码文字渲染失败，本次已跳过；更换片幅或重启「边码文字」后将重试"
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
                status = "当前构图下片边渲染失败，已临时关闭；可通过「诊断」导出日志"
                return b3
            }
            forceNoOverscan = false
        }
        Diagnostics.log("heal", "三级重试都没出图（连片边都关了），问题在更底层")
        status = "渲染失败（三次重试均未成功），请通过「诊断」导出日志"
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
        // [r15] 平均色看不出"色偏有没有被压平"：一张偏青一张偏黄，RGB 平均可以正好抵平。
        // 所以同时收饱和度 —— 负片们如果全是 0.02~0.04，那就是真的没上色，不是"差别小"。
        val sats = ArrayList<Float>(ids.size)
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
                    // [r17] 颗粒要开。它在缩略图里是**唯一还能看出胶片差别的那一半**：
                    // 配平之后各胶片的色调几乎一样，剩下的就是颗粒结构与反差。原来这里
                    // 为了提速把颗粒一起关了，于是 26 张缩略图干净得像同一张图。
                    // 只开主颗粒层（sublayers 关掉，那是逐层叠加的多次噪声，最贵的一档）。
                    // [r94] 颗粒也跟着**这一格自己的胶片**走：格子里比的就是"换这支片
                    // 洗出来什么样"，颗粒是其中一半，用当前选中那支的系数会把差别抹平。
                    val grainOn = StockGrain.amount(fs, grainAmount) > 0f
                    val grainEff = StockGrain.amount(fs, grainAmount)
                    eng.setParams(s, "{\"film_stock\":\"$fs\",\"print_stock\":\"$ps\"$hs,"
                        + inDelta
                        // [r38] 负片反差必须带上：缩略图是"这卷片洗出来什么样"，反差不对
                        // 就又是一处"格子里和成片不一样"。粘性 delta 不传会沿用上一组的值，
                        // 所以每张都显式写。
                        + "\"density_curve_gamma\":$densityGamma,"
                        // [r15] 自动曝光必须开 —— 这是"缩略图颜色全一样"的真正原因。
                        // 原来这里写 auto_exposure:false（为了省掉每张一次的测光），可引擎在
                        // 关掉 AE 时用负片的固定密度印相：每种负片都被印到同一个中灰上，
                        // 26 张的平均色只差 1~2/255，看起来就是"负片全都一个色"。
                        // 主图一直是正常的，因为 buildDelta 从不下发这一项，走引擎默认的 true。
                        + "\"auto_exposure\":true,\"auto_exposure_method\":\"center_weighted\","
                        + "\"exposure_compensation_ev\":0.0,"
                        + "\"grain_active\":$grainOn,\"grain_amount\":$grainEff,\"grain_sublayers_active\":false,"
                        // 片边/日期背印在 96 dp 上完全看不见，却是整个流水线里最贵的一步（CPU 光栅化 +
                        // GPU 合成），26 张里白白多花一倍时间。显式关掉，别依赖粘性 delta 的默认值。
                        + "\"overscan_active\":false,\"date_imprint_active\":false,"
                        + "\"halation_active\":false,\"dir_couplers_active\":false,\"glare_active\":$keepGlare,"
                        // [r18] 「原色」：按**这一格自己的胶片**算偏移（不是当前选中的那支）。
                        // 缩略图用的滤片刻度、偏移量与主图完全同一套，否则格子里看到的颜色
                        // 和选下去渲出来的成片对不上 —— 那比"看不清差别"更糟。
                        + filterShiftDelta(fs, filmTrueColor, 0f, 0f)
                        + "}")
                    val b = eng.renderToBitmap(s, "live", quiet = true)
                    if (b != null) {
                        out["$fs@$ps"] = b
                        ThumbStore.save(ctx, photoKey, fs, ps, b)
                        avgs.add(avgHex(b))
                        sats.add(avgSat(b))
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
        val satsSorted = sats.sorted()
        Diagnostics.log("thumb", "缩略图完成 ${out.size}/${ids.size} 张 ${System.currentTimeMillis() - t0}ms" +
            (if (avgs.isNotEmpty()) " 色=[${avgs.joinToString(",")}] distinct=${avgs.distinct().size}" else "") +
            (if (satsSorted.isNotEmpty()) " 饱和=${"%.3f".format(satsSorted.first())}/${"%.3f".format(satsSorted[satsSorted.size / 2])}/${"%.3f".format(satsSorted.last())}" else "") +
            (if (fail > 0) " 渲染失败=$fail" else "") +
            (if (gatePreempt) " 让位主渲染" else "") +
            (if (staleFlag) " 已过期" else "") +
            " 色彩=" + (if (filmTrueColor) "原色(不校色)" else "校色"))
        return out
    }

    // 屏幕上**真正需要**的那一批：可见集为空（首帧、或面板还没布局）时退回全组，
    // 否则第一帧会一格图都没有。
    //
    // r148.4：补渲循环的"还缺几张"必须和这里用同一个判据。之前 `missingNow()` 数的是
    // 整组 122 支，而 renderMissingThumbs 只渲可见的 32 支 —— 122−32=90，于是每张照片
    // 导入后都白跑 4 轮 × 1.2 s（日志里"还缺 90 格"和同一毫秒的"网格…缺 0"互相打脸），
    // 实际一张都没补，最后一次还会误报"等下次切换再试"。
    fun thumbNeed(section: Int, filmId: String, printId: String): List<Variant> {
        val activeId = if (section == 1) printId else filmId
        val pool = if (section == 1) PRINT_VARIANTS else FILM_VARIANTS
        val vis = visibleStock
        return (if (vis.isEmpty()) pool else pool.filter { it.id in vis })
            .sortedBy { if (it.id == activeId) 0 else 1 }
    }

    // 主渲染优先补渲：先吃磁盘缓存，再只渲当前组真正缺的那几张。
    fun renderMissingThumbs(eng: SpektraEngine, ts: Triple<FloatArray, Int, Int>, photoKey: String,
                            section: Int, filmId: String, printId: String) {
        // [r17] 「胶片本色」换的是滤片，同一张照片渲出来的颜色是另一套 —— 磁盘缓存必须分命名空间，
        // 否则开了本色却读到"自动配平"那批图，看起来就是开关没反应。
        val pk = if (filmTrueColor) "$photoKey#vc" else photoKey
        // [r15] 当前选中的那一格排到最前面：开了自动曝光以后每张都多一次测光，
        // 整组渲完要几秒；至少让用户先看到自己正看着的那个型号是对的。
        val need = thumbNeed(section, filmId, printId)
        // 1) 磁盘命中：同一张照片＋同一组胶片/相纸，颜色不会变，没必要重算
        val fromDisk = HashMap<String, Bitmap>()
        if (pk.isNotEmpty()) {
            for (v in need) {
                val k = if (section == 0) "${v.id}@$printId" else "$filmId@${v.id}"
                if (thumbBase[k] != null) continue
                val fs = if (section == 0) v.id else filmId
                val ps = if (section == 0) printId else v.id
                // [r38] 磁盘里存的是**引擎原样**（不带调色），所以命中即进 thumbBase，
                // 再由下面的派生 effect 统一套 Layer 2。
                ThumbStore.load(ctx, pk, fs, ps)?.let { fromDisk[k] = it }
            }
            if (fromDisk.isNotEmpty()) {
                synchronized(thumbLock) { thumbBase = thumbBase + fromDisk }
                Diagnostics.log("thumb", "磁盘命中 ${fromDisk.size} 张（section=$section）")
            }
        }
        val missing = need.filter {
            val k = if (section == 0) "${it.id}@$printId" else "$filmId@${it.id}"
            thumbBase[k] == null
        }
        if (missing.isEmpty()) return
        val myReq = thumbReq
        runCatching {
            val add = renderThumbs(eng, ts, pk, filmId, printId, missing, section) { thumbReq != myReq }
            // 合并时以"渲染结果 + 已命中"为准；期间若被清空（换照片）就不再写回旧图
            if (thumbReq == myReq) synchronized(thumbLock) { thumbBase = thumbBase + add }
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            try {
                Diagnostics.log("init", "创建引擎")
                GpuBudget.attach(ctx)
                Diagnostics.log("init", GpuBudget.learnedNote())
                val e = SpektraEngine(ctx); engine = e
                if (e.initError != null) { engineError = "引擎初始化失败：${e.initError}"; Diagnostics.log("init", "create FAIL: ${e.initError}") }
                else {
                    Diagnostics.log("init", "create OK")
                    // [r49.3] 冷启动「系统分享进来」为什么不渲染缩略图 —— 这是一条**竞态**，
                    // 只有在分享冷启动时才成立（普通点「导入照片」时 init 早就跑完了）：
                    //
                    //   create OK(116ms) → engine 赋值 → 分享的 LaunchedEffect 立刻把图交给
                    //   导入流程 → 导入线程在 412ms 设好 thumbSrc/thumbPhotoKey（真照片）
                    //   → 而 init 这条线程还在跑测试帧，直到 875ms 才回来把 thumbSrc 和
                    //   thumbPhotoKey **改回内置测试图 / BUILTIN_KEY**。
                    //
                    // 于是缩略图那一组拿着「测试图 + builtin-test」去渲、去查缓存，
                    // 真照片的 34 张一张都不会出现 —— 用户看到的就是「分享进来，小预览没了」。
                    // 顺带它还白占半秒引擎锁，把导入的首帧挤到后面。
                    //
                    // 两条处理：有待处理的图就整段跳过测试帧；就算跑完了，也只在 thumbSrc
                    // 仍为空（=还没有真照片接手）时才认领它。
                    if (pendingShare.value != null || pendingImport.value != null) {
                        Diagnostics.log("init", "已有分享/导入待处理，跳过内置测试帧")
                    } else {
                        val testPx = generateTestFrame(960, 720)
                        val s = e.open(testPx, 960, 720, 3, "{\"preview_long_edge\":1280}")
                        session = s
                        val b = doRender(e, s, "init")
                        previewBase = b
                        renderedEv = exposureEv
                        // [r9] 没导入照片时，网格里也先给出「每种胶片/相纸 × 内置测试图」的缩略图 ——
                        // 256 px 一套只要几百毫秒，而且写在磁盘缓存里（key=builtin-test），
                        // 之后每次冷启动直接命中。否则用户先看到的是 26 个空格子，会以为缩略图坏了。
                        // [r49.3] 认领前再确认一次：这几百毫秒里分享/导入可能已经把真照片
                        // 的 thumbSrc 设好了，绝不能再盖回测试图。
                        if (thumbSrc == null && pendingImport.value == null && pendingShare.value == null) {
                            val ts0 = downsampleFloat(testPx, 960, 720, ThumbStore.SRC_EDGE)
                            thumbSrc = ts0
                            thumbPhotoKey = ThumbStore.BUILTIN_KEY
                        } else {
                            Diagnostics.log("init", "测试帧已完成，但已有真照片接管缩略图源，不覆盖")
                        }
                    }
                }
            } catch (t: Throwable) { engineError = t.stackTraceToString().take(1500); Diagnostics.log("init", "异常: ${t.message}") }
        }
    }

    // 批量冲洗
    var showBatch by remember { mutableStateOf(false) }
    var batchUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var batchStates by remember { mutableStateOf<List<String>>(emptyList()) }
    var batchRunning by remember { mutableStateOf(false) }
    var batchStop by remember { mutableStateOf(false) }
    // 胶片/相纸格的预览：**只有缩略图这一路**（r49.2）。
    //
    // 这里原来还有一条「实拍小样」支路（另开会话，给每个型号渲染一张 128 px），它一直
    // 是死的，而且死得很安静：`preview_long_edge` 的合法区间是 800…8192（params.cpp
    // 的 schema，诊断里那份 JSON 也写着），传 128 会被 validate_delta 当越界拒掉，
    // setParams 抛异常 → runCatching 吞成 null → continue，一张都出不来。就算出来了
    // 也不算同一张图 —— 它没带 input_color_space / input_cctf_decoding，引擎会把
    // sRGB 像素按线性 ProPhoto 解释，又亮又平。
    //
    // 而它想做的事，格子里的缩略图（ThumbStore，同一张照片 × 每个胶片/相纸）已经在做，
    // 而且更准：带自动曝光、只开主颗粒层、结果写磁盘缓存。所以这 26 次多余的开会话
    // 和 26 句必然失败的 setParams 一起去掉，格子只认缩略图缓存。

    val batchPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(50)
    ) { uris ->
        batchUris = uris
        batchStates = uris.map { "等待" }
    }

    /**
     * FotoFilm 的批量冲洗（r171.9.31）。
     *
     * 和 Deyva 那条**不能共用**：那边是 session → setParams → renderFrame → Layer2，
     * 这边是"解码一张 → 整帧冲一遍 → 存"。硬套前面的流水线会得到一批空图。
     */
    fun runFotuBatch() {
        val photos = batchUris
        if (photos.isEmpty()) return
        val cfgNow = fotuCfg
        batchRunning = true; batchStop = false
        batchStates = photos.map { "等待" }
        DepthBokehGuard.busy = true
        Thread {
            var ok = 0
            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
            photos.forEachIndexed { i, uri ->
                if (batchStop) return@forEachIndexed
                mainHandler.post { batchStates = batchStates.toMutableList().also { it[i] = "冲洗中…" } }
                try {
                    val src = decodeFotuSource(ctx, uri) ?: throw IllegalStateException("解不开")
                    val out = FotufilmEngine.render(ctx, src, cfgNow)
                        ?: throw IllegalStateException(FotufilmEngine.lastError ?: "冲洗失败")
                    val graded = OssColorLab.applyFromPrefs(ctx, out, fullRes = true)
                    if (graded !== out) out.recycle()
                    var finalBmp = applyPhotoDepthBokeh(ctx, graded, OssPrefs.load(ctx))
                    if (finalBmp !== graded) graded.recycle()
                    val nm = "DeyvaFoto_${stamp.format(java.util.Date())}_${i + 1}"
                    val saved = saveJpegToGallery(ctx, finalBmp, nm)
                    finalBmp.recycle()
                    if (!saved) throw IllegalStateException("写入失败")
                    ok++
                    mainHandler.post { batchStates = batchStates.toMutableList().also { it[i] = "已保存" } }
                } catch (t: Throwable) {
                    Diagnostics.log("batch", "FotoFilm 第 ${i + 1} 张失败: ${t.message}")
                    mainHandler.post {
                        batchStates = batchStates.toMutableList()
                            .also { it[i] = "失败：${t.message?.take(48)}" }
                    }
                }
            }
            mainHandler.post {
                DepthBokehGuard.busy = false
                batchRunning = false
                status = "批量冲洗完成（FotoFilm）：$ok / ${photos.size} 张"
            }
        }.start()
    }

    /** 批量冲洗：当前设置跑一遍选中的每张（逐张 open → 渲染 → 调色 → 写相册）。 */
    fun runBatch() {
        // 两套引擎的流水线完全不同：FotoFilm 走自己那条。
        if (engineKind == EngineKind.FOTU) { runFotuBatch(); return }
        val eng0 = engine ?: run { status = "引擎未就绪"; return }
        val photos = batchUris
        if (photos.isEmpty()) return
        val delta = buildDelta(inputRawOverride = false)
        val toneNow = tone
        val sceneNow = sceneCurve
        batchRunning = true; batchStop = false
        batchStates = photos.map { "等待" }
        DepthBokehGuard.busy = true
        Thread {
            var ok = 0
            // [r171.9.104] 批量用独立引擎，和主界面预览互不抢同一个 VkDevice；
            // 连续冲洗多张高分辨率照片时，显存不会在旧 device 里逐张累积。
            var curEng: SpektraEngine = runCatching {
                SpektraEngine(ctx).let { if (it.initError == null) it else { it.destroy(); eng0 } }
            }.getOrDefault(eng0)
            var ownsEng = curEng !== eng0

            fun renderOne(e: SpektraEngine, uri: Uri, index: Int) {
                var sess = 0L
                try {
                    val px0 = decodePhotoToFloat(ctx, uri, e) ?: throw IllegalArgumentException("解不开")
                    val px = if (sceneNow.isIdentity) px0
                             else Triple(SceneCurve.apply(px0.first, sceneNow), px0.second, px0.third)
                    sess = withEngineGate(60000L, "batch open") {
                        e.open(px.first, px.second, px.third, 3, "{\"preview_long_edge\":1280}")
                    } ?: 0L
                    if (sess == 0L) throw IllegalStateException(e.lastError() ?: "打开失败")
                    val frame = withEngineGate(90000L, "batch render") {
                        e.setParams(sess, delta)
                        // 测光失败不该让这张作废（例如自动测光被关掉）：照当前曝光继续
                        runCatching { e.solve(sess, "exposure") }
                        try {
                            e.renderFrame(sess, "full")
                        } catch (t: Throwable) {
                            // [r171.12] 片边画布是一整块 3×float 的 SSBO，128 MiB 的
                            // Adreno（8 Gen 3 这一代）只装得下约 11 MP。full 档按源图
                            // 排版的画布越过这条线时，dispatch 直接报
                            // `spk_overscan_canvas: buffer exceeds maxStorageBufferRange`。
                            // 单张导出早就有预算判定，批量这条一直没算过账 —— 这里补上：
                            // 按同一套预算退回 live 档重渲一次。
                            if (GpuBudget.isDeviceLost(t.message)) throw t
                            val area = overscanRatios(e, sess, px.second, px.third,
                                overscanActive && !forceNoOverscan).area
                            val plan = GpuBudget.planExport(e, px.second, px.third, 1.0, area, 0)
                                ?: throw t
                            Diagnostics.log("batch", "full 渲染失败（${t.message}），" +
                                "按 ${plan.liveEdge} 长边重渲：${plan.note ?: "预算退回"}")
                            runCatching {
                                e.setParams(sess, "{\"preview_long_edge\":${plan.liveEdge}}")
                            }
                            e.renderFrame(sess, plan.tier)
                        }
                    } ?: throw IllegalStateException("渲染失败")
                    // 影调（Layer 2）与主界面同一份配置，批量出的图和单张导出一致。
                    // [r49.1] 数字中间片例外：引擎给的是 Cineon 码值，必须和预览/单张
                    // 导出一样先过 DI 视图，而且 16 bit 通道里也是码值，不能拿来调色。
                    // 之前这里直接 apply16 → 批量出来的 DI 片子是一批灰图。
                    val diView = diActive && !effectiveScan
                    val toned = if (diView) {
                        val raw = frame.toBitmap() ?: throw IllegalStateException("转换失败")
                        val viewed = DiView.apply(raw)
                        if (viewed !== raw) raw.recycle()
                        if (toneNow.isIdentity) viewed else Layer2.apply(viewed, toneNow)
                    } else runCatching { Layer2.apply16(frame.px, frame.w, frame.h, toneNow) }.getOrNull()
                    val bmp: android.graphics.Bitmap = toned
                        ?: (frame.toBitmap() ?: throw IllegalStateException("转换失败"))
                    val graded = OssColorLab.applyFromPrefs(ctx, bmp, fullRes = true)
                    if (graded !== bmp) bmp.recycle()
                    var finalBmp = applyPhotoDepthBokeh(ctx, graded, OssPrefs.load(ctx))
                    if (finalBmp !== graded) graded.recycle()
                    val nm = "Deyva_${java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())}_${index + 1}"
                    val saved = saveJpegToGallery(ctx, finalBmp, nm)
                    finalBmp.recycle()
                    if (!saved) throw IllegalStateException("写入失败")
                } finally {
                    if (sess != 0L) runCatching { e.sessionRelease(sess) }
                }
            }

            photos.forEachIndexed { i, uri ->
                if (batchStop) return@forEachIndexed
                mainHandler.post { batchStates = batchStates.toMutableList().also { it[i] = "冲洗中…" } }
                var lastErr: String? = null
                try {
                    renderOne(curEng, uri, i)
                    ok++
                    mainHandler.post { batchStates = batchStates.toMutableList().also { it[i] = "已保存" } }
                } catch (t: Throwable) {
                    lastErr = t.message
                    // VkResult -4 是这颗 VkDevice 坏了，同一 device 上怎么降档都没用，
                    // 只能重建引擎后按同一设置重试这一张（与单张导出同口径）。
                    if (GpuBudget.isDeviceLost(lastErr)) {
                        Diagnostics.log("batch", "第 ${i + 1} 张设备丢失（$lastErr），重建引擎后重试")
                        if (ownsEng) runCatching { curEng.destroy() }
                        val ne = runCatching {
                            SpektraEngine(ctx).let { if (it.initError == null) it else { it.destroy(); null } }
                        }.getOrNull()
                        if (ne != null) {
                            curEng = ne; ownsEng = true
                            try {
                                renderOne(curEng, uri, i)
                                ok++
                                mainHandler.post {
                                    batchStates = batchStates.toMutableList().also { it[i] = "已保存" }
                                }
                                return@forEachIndexed
                            } catch (t2: Throwable) {
                                lastErr = t2.message
                                Diagnostics.log("batch", "第 ${i + 1} 张重建后仍失败: $lastErr")
                            }
                        } else {
                            curEng = eng0; ownsEng = false
                            Diagnostics.log("batch", "第 ${i + 1} 张重建引擎失败，退回主引擎")
                        }
                    }
                    Diagnostics.log("batch", "第 ${i + 1} 张失败: $lastErr")
                    mainHandler.post {
                        batchStates = batchStates.toMutableList().also { it[i] = "失败：${lastErr?.take(48)}" }
                    }
                }
            }
            if (ownsEng) runCatching { curEng.destroy() }
            mainHandler.post {
                DepthBokehGuard.busy = false
                batchRunning = false
                status = "批量冲洗完成：$ok / ${photos.size} 张"
            }
        }.start()
    }

    // 叠片：0 = 双重曝光，1 = 半格组
    var compMode by remember { mutableIntStateOf(0) }
    val compPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val cur = photoData
        if (uri == null) return@rememberLauncherForActivityResult
        if (cur == null) { status = "请先导入底片，再选择第二张进行叠片"; return@rememberLauncherForActivityResult }
        compositeBusy = true
        status = if (compMode == 1) "正在拼半格组…" else "正在叠两次曝光…"
        Thread {
            try {
                // 第二张按 sRGB 解码；RAW 的第一张先落到显示空间，两张才好相加
                val second = decodePhotoToFloat(ctx, uri, engine) ?: throw IllegalArgumentException("第二张解不开")
                val first = if (photoIsRaw) {
                    val b = makeThumb(cur.first, cur.second, cur.third, 3000, true)
                        ?: throw IllegalArgumentException("第一张转显示空间失败")
                    Composite.bitmapToFloats(b).also { b.recycle() }
                } else Triple(cur.first, cur.second, cur.third)
                val px = if (compMode == 1) Composite.halfFramePair(first, second, 2400)
                         else Composite.doubleExposure(first, second, 1f, false)
                val bmp = Composite.toBitmap(px.first, px.second, px.third)
                    ?: throw IllegalArgumentException("合成失败")
                val f = File(ctx.cacheDir, "composite_${System.currentTimeMillis()}.jpg")
                java.io.FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 96, it) }
                bmp.recycle()
                Diagnostics.log("composite", "mode=$compMode ${px.second}x${px.third} -> ${f.name}")
                mainHandler.post {
                    if (compMode == 1) {
                        overscanActive = true
                        overscanFormat = "135_half"
                        pairActive = true
                        osCropCx = 0.5f; osCropCy = 0.5f; osZoom = 1f
                    }
                    compositeFrom = srcUri
                    compositeBusy = false
                    status = if (compMode == 1) "半格组已拼好，正在冲洗…" else "双重曝光已叠好，正在冲洗…"
                    keepSettingsOnImport = true
                    pendingImport.value = Uri.fromFile(f)
                }
            } catch (t: Throwable) {
                Diagnostics.log("composite", "失败: ${t.message}")
                mainHandler.post { compositeBusy = false; status = "叠片失败：${t.message}" }
            }
        }.start()
    }
    // [r48] 系统分享进来的图：**等引擎就绪**再交给导入流程。
    // 冷启动分享时，图（已经在缓存里）比引擎初始化先到，直接塞 pendingImport 会撞上
    // "引擎未就绪"然后把图丢掉；这里挂住，引擎一就绪立刻接上。
    // 顺手把相册/观片台关掉：分享进来是要"看这张图"，新图不该被压在全屏页底下。
    val shared = pendingShare.value
    LaunchedEffect(shared, engine) {
        if (shared != null && engine != null) {
            showGallery = false
            lightTablePhotos = null
            pendingImport.value = shared
            pendingShare.value = null
        }
    }

    val pending = pendingImport.value
    // 主渲染优先：导入/切换时置 true，缩略图渲染让位，避免缩略图抢锁饿死主渲染(25s超时)
    var importBusy by remember { mutableStateOf(false) }
    // 引擎一当前真正持有会话并渲染过的源片：切引擎时靠它判断"这张图引擎一认不认得"。
    var deyvaSrcUri by remember { mutableStateOf<Uri?>(null) }
    LaunchedEffect(pending) {
        if (pending != null) {
            status = "正在解码照片…"
            Diagnostics.log("import", "收到 Uri=$pending")
            // [r171.9.24] 换片即出厂。上一张的曝光/片边/日期/暗房是**针对那张照片**
            // 的调整，带到下一张上只会让新片一开始就是错的（而且用户很难判断
            // 哪些是"上一张留下的"）。这里不 commit：紧接着的导入自己会出图，
            // 再推一次 renderTick 只会让引擎拿旧会话白跑一帧。
            // [r171.9.27] 「关于」页开关可关掉它：关掉后沿用上一张的全部调整。
            // 叠片/撤销叠片始终走 keepSettingsOnImport，不清 —— 见上面的声明。
            if (!keepSettingsOnImport && resetOnImport) {
                resetAllAdjustments(commit = false)
                Diagnostics.log("import", "换片：调整已复位到出厂")
            } else if (!keepSettingsOnImport) {
                Diagnostics.log("import", "换片：沿用上一张调整（关于页开关已关）")
            }
            keepSettingsOnImport = false
            importBusy = true
            withContext(Dispatchers.Default) {
                // RAW 解码时引擎已经把会话建好（几十到几百 MB 的 native 内存），
                // 但它要等到下面 `withEngineGate(open)` 才被接管。在那之前任何一步
                // 抛异常（下采样 OOM、场景曲线、缩略图生成）都会让这份内存没人释放 ——
                // 记着句柄，catch 里兜底。
                var rawSession = 0L
                try {
                    val eng = engine ?: throw IllegalStateException("引擎未就绪")
                    // [r40] 旧图**先不动**：解码成功之后再清。旧版在这里就清空，于是
                    // 一张解不开的图会把胶片条变成一片白板 —— 用户看到的是「App 坏了」，
                    // 而不是「这张照片导不进来」。
                    // RAW 检测：photopicker 的 Uri 尾段只有数字无扩展名，用 DISPLAY_NAME 拿真实文件名
                    val seg = rawDisplayName(ctx, pending)
                    photoIsRaw = RAW_EXTS.any { seg.endsWith(".$it") }
                    // r169：哈苏 3FR 的机内裁切。只在导入那一刻读文件头，
                    // 结果存 state；其它 RAW / JPEG 一律清空。
                    cameraCrop = if (seg.endsWith(".3fr", ignoreCase = true)) {
                        val r = ctx.contentResolver.openInputStream(pending)?.use { HasselbladCrop.read(it) }
                        if (r != null) Diagnostics.log("import", "3FR 机内裁切 ${"%.4f".format(r.x)},${"%.4f".format(r.y)} ${"%.4f".format(r.w)}×${"%.4f".format(r.h)}")
                        r
                    } else null
                    // [r11 第 4 批] 记下源片：导出命名 token 的「原片名」+ 继承 EXIF 的来源
                    srcUri = pending
                    srcName = displayStemName(ctx, pending)
                    Diagnostics.log("import", "源片名=$srcName")
                    var decoded: Triple<FloatArray, Int, Int>
                    var rawInfo: RawSession? = null
                    if (photoIsRaw) {
                        // 解码与 spk_open 是同一个 JNI 调用，只能整段进闸门：r5 的
                        // 教训是任何与渲染并发的 open 都可能在同一缓冲池上撞车。
                        // 导入是用户明确动作，等这几秒比偶发卡死可接受。
                        val imp = withEngineGate(90000L, "import raw") { importRaw(ctx, pending, eng) }
                        if (imp != null) {
                            rawInfo = imp.session
                            rawSession = imp.session.session
                            decoded = imp.thumb
                            Diagnostics.log(
                                "import",
                                "RAW 解码成功(引擎 LibRaw→会话)：工作 ${imp.session.width}×${imp.session.height}，" +
                                    "有效 ${imp.session.activeW}×${imp.session.activeH}，" +
                                    "帧 ${imp.session.frameW}×${imp.session.frameH}，" +
                                    "裁右/下 ${imp.session.cutX}/${imp.session.cutY}px"
                            )
                        } else {
                            Diagnostics.log("import", "RAW 直开失败：${eng.rawLastError()}；回退系统解码器")
                            photoIsRaw = false
                            // 相机内拍的 DNG 与 JPEG 同基名（f_<ts>.dng / f_<ts>.jpg）。
                            // 引擎的 LibRaw 万一解不了这张 DNG，就退回同一帧的 JPEG ——
                            // 让"按 RAW 冲洗"最多是没赚到，而不是整张冲不出来。
                            val sib = pending.fileSibling("jpg") ?: pending.fileSibling("heic")
                            decoded = (sib?.let { decodePhotoToFloat(ctx, it, eng) })
                                ?: decodePhotoToFloat(ctx, pending, eng)
                                ?: throw IllegalArgumentException("无法解码所选图片")
                        }
                    } else {
                        decoded = decodePhotoToFloat(ctx, pending, eng)
                            ?: throw IllegalArgumentException("无法解码所选图片")
                    }
                    // 解码曲线：只对栅格照片做（RAW 的像素在 native 会话里，拿不到 Java 数组）。
                    // 每次导入都从"刚解出来的原片"上重算，所以反复应用不会层层叠加。
                    // [r49.3] baseDecoded 留住**未套曲线**的那一份：长按「原图」要的是它
                    // （以前这里是套完曲线再 makeThumb，所谓"原图"其实是套过解码曲线的图），
                    // 场景重算也从它出发。SceneCurve.apply 返回新数组，原片本身不被改写，
                    // 所以这里不需要额外复制，不涨内存。
                    // r171.9.4：导入新照片时清掉上一张的宽容度测量与待提交 delta。
                    // 否则开关关着时 latitudeJson 还是旧片的，点「按建议调整冲洗」
                    // 会把旧片的 params_delta 套到新片上 —— 引擎接受但效果全错。
                    latitudeJson = null
                    latitudeDeltaRef.set(null)
                    val baseDecoded = decoded
                    if (!photoIsRaw && !sceneCurve.isIdentity) {
                        decoded = Triple(SceneCurve.apply(decoded.first, sceneCurve), decoded.second, decoded.third)
                        Diagnostics.log("scene", "解码曲线已应用 ev=${sceneCurve.ev} sh=${sceneCurve.shadow} hi=${sceneCurve.highlight}")
                    }
                    sceneApplied = if (photoIsRaw) SceneCurve.Cfg() else sceneCurve
                    // 解码成功，现在才放掉上一张的源数据与缩略图缓存（大 FloatArray，
                    // 否则连续导入会内存累积 OOM；不清 thumbCache 则新照片仍显示上一张）。
                    photoData = null
                    // [r38] 两层一起清：只清显示层的话，派生 effect 会立刻用旧照片的
                    // thumbBase 重新填回来，等于没清。
                    // [r49.3] 必须同时把 thumbReq 推进一格：上一条照片的缩略图渲染可能
                    // 还挂在引擎锁后面排队，它拿到锁后会往"新照片"的 key 里写旧图
                    // （out 的 key 只有 胶片@相纸，没有照片指纹），画面上就是新图配旧样片。
                    thumbReq++
                    synchronized(thumbLock) { thumbBase = emptyMap() }
                    thumbCache = emptyMap()
                    photoData = decoded
                    // 台账要报「工作源」而不是预览小图：导出、片边、裁切都按工作源算。
                    if (rawInfo != null) {
                        sourceW = rawInfo.width; sourceH = rawInfo.height
                        // 「相机原生」报有效成像区（已裁遮罩边），不把光学黑算进分辨率
                        nativeW = rawInfo.activeW; nativeH = rawInfo.activeH
                    } else {
                        sourceW = decoded.second; sourceH = decoded.third
                        nativeW = 0; nativeH = 0
                    }
                    Diagnostics.log("import", "解码 OK 工作源 ${sourceW}x$sourceH")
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
                    val s = withEngineGate(60000L, "import open") {
                        if (session != 0L) { runCatching { eng.sessionRelease(session) }; session = 0L }
                        // RAW 的会话在解码时已经建好（像素没有经过 Java 堆），这里只接管；
                        // 其它格式照旧从 float 源 open。
                        rawInfo?.session
                            ?: eng.open(decoded.first, decoded.second, decoded.third, 3,
                                        "{\"preview_long_edge\":1280}")
                    } ?: 0L
                    if (s == 0L) {
                        // r148.4：闸门 60 s 超时（大画布在渲、或引擎卡死）时，RAW 的会话
                        // 已经在解码阶段建好，却一次都没被接管 —— 不管它，这几百 MB
                        // （45 MP 的 float + GPU 缓冲）就一直挂在 native 里。
                        // 只有"没接管成功"才释放；接管成功时所有权已经移交给 session。
                        rawInfo?.session?.takeIf { it != 0L }?.let {
                            runCatching { eng.sessionRelease(it) }
                            rawSession = 0L
                            Diagnostics.log("import", "闸门超时未接管，已释放 RAW 会话")
                        }
                        throw IllegalStateException("打开图片失败：${eng.lastError()}")
                    }
                    session = s
                    // 所有权已交给 session，catch 不必再管它
                    rawSession = 0L
                    // [r25] RAW 的 float 是线性 ProPhoto：这里的 true 让 makeThumb 补上
                    // ProPhoto→sRGB 矩阵与 sRGB 编码曲线，否则长按「原图」是一片死黑。
                    // [r49.3] 用 baseDecoded（未套解码曲线）：长按要对比的是「原片」，
                    // 不是"已经按当前曲线修过一遍"的图。
                    photoBmp = makeThumb(baseDecoded.first, baseDecoded.second, baseDecoded.third, 1600, photoIsRaw)
                    // 换了照片，上一张的取景位置没有意义：回到居中、不放大
                    osCropCx = 0.5f; osCropCy = 0.5f; osZoom = 1f
                    setStep(0, true, false)
                    // r171.9.10：RAW 按本机预算缩过的时候，把这句写明「原图多少」。
                    // 只报一个比相机小的数字，用户会当成缺陷报上来（"提示分辨率低"），
                    // 而实际上这是堆与单块缓冲的硬上限，不是解码出错。
                    status = if (rawInfo != null &&
                        nativeW.toLong() * nativeH > sourceW.toLong() * sourceH * 101 / 100)
                        "已导入 ${sourceW}×${sourceH}，正在冲洗…（原图 ${nativeW}×${nativeH}，按本机内存缩放）"
                    else
                        "已导入 ${sourceW}×${sourceH}，正在冲洗…"
                    val b = renderWithHeal(eng, s, "import")
                    // 失败时保留上一帧，不要把画面清空成转圈（转圈会让人以为整个 App 挂了）
                    if (b != null) {
                        previewBase = b
                        deyvaSrcUri = pending
                        renderedEv = exposureEv
                        // [r25] 色相诊断：把「原图」与「冲洗后」的平均色相并排打出来。
                        // 用户反馈"绿叶冲洗后变黄绿"时，这一行能直接回答是引擎把绿推向了黄
                        // （Δ 很大），还是胶片本身就该这样（Δ 在 10° 以内，属负片对叶绿素的
                        // 正常响应）。按饱和度加权做圆周平均，0°/360° 不会互相抵消。
                        val inH = photoBmp?.let { avgHueSat(it) }
                        val outH = avgHueSat(b)
                        if (inH != null) {
                            // [r26] 两个坑都在这儿：
                            //  ① 字符串用 + 拼起来再 .format(...) —— 必须整体加括号，否则
                            //    `.format` 只作用在后半截，前半截的 %.1f 原样打出来（r25 的日志
                            //    里就是 "原图=%.1f° 成片=%.1f°"）。顺带一提，那行里挤出来的数字
                            //    其实是错位的：73.852 是原图色相、63.530 是成片色相、−10.32 才是
                            //    Δ、0.54 是原图饱和。所以结论（Δ ≈ −10°）是能用的，只是没法看。
                            //  ② 全图平均色相会被占大面积的黄褐/天空稀释，看不出"叶子"到底变了多少，
                            //    所以再单打一行绿带（75°–165° 且饱和度 ≥0.12）的占比与平均色相。
                            logColourPair("导入", inH, outH)
                        }
                    }
                    // [r94] 换了一张底片 = 新的一卷：撤销栈不能跨片。跨片的"撤销"会把
                    // 上一张的裁剪、片边、配方整套套到这一张上，用户根本没想做这件事。
                    undoStack.clear(); redoStack.clear(); pushHistory()
                    // FotoFilm 也换了一张：它自己的撤销栈同样不能跨片
                    fotuUndoStack.clear(); fotuRedoStack.clear()
                    fotuUndoStack.add(FotufilmRecipe.snapshot(fotuCfg))
                    status = if (b != null) "冲洗完成" else if (renderWedged) "引擎异常，正在重建…" else "冲洗未完成，点'诊断'"
                } catch (t: Throwable) {
                    // 导入中途失败（下采样 OOM / 缩略图 / EXIF）：RAW 会话如果还没被
                    // 接管，必须还回 native，否则那几十到几百 MB 会一直挂着。
                    if (rawSession != 0L) {
                        runCatching { engine?.sessionRelease(rawSession) }
                        Diagnostics.log("import", "导入失败，已释放未接管的 RAW 会话")
                    }
                    status = "导入失败：${t.message}"
                    Diagnostics.log("import", "异常: ${t.message}")
                }
                finally {
                    importBusy = false
                    // 消费掉这次导入：不清空的话，再点同一张图时 Uri 值与旧状态相等，
                    // LaunchedEffect(pending) 不会重启，用户看到的就是"点了没反应 / 认不到图"。
                    pendingImport.value = null
                }
            }
        }
    }
    // 从引擎二切回引擎一时对齐源片：导入流程本身与引擎无关，但引擎二预览期间若发生
    // 资源竞争导致引擎一没开成会话，previewBase 还停在上一张；这里按 srcUri 补一次导入，
    // 保证切过去一定看得到当前这张照片。
    LaunchedEffect(engineKind, srcUri, deyvaSrcUri) {
        if (engineKind == EngineKind.DEYVA && srcUri != null &&
            deyvaSrcUri != srcUri && !importBusy) {
            Diagnostics.log("import", "切引擎对齐：引擎一重新认领 $srcUri")
            pendingImport.value = srcUri
        }
    }
    // 缩略图懒加载：依赖 section + 当前胶片/相纸，切胶片/切相纸都会让组合 key 失效而重渲（色调反映 胶片×相纸）。
    // 只渲当前 tab 对应组，用版本号让切 tab 取消过期渲染；importBusy 期间让位主渲染，避免抢锁饿死。
    // [r18] 「原色 / 校色」切换。
    //
    // r17 那版是靠重开会话换 c/m/y 中性滤片实现的，**根本没生效**：引擎在 set_params
    // 里换胶片时会 init_params + digest()，而 digest() 一定会用
    // engine/resources/neutral_print_filters.json 把 c/m/y 三支中性滤片改写回这支
    // 胶片自己的值（engine.cpp:1790）。所以"发一套共用滤片"只在**不在那张表里**的
    // 胶片上保留下来（目前只有 4 支黑白片），其余 22 支照旧被配平 —— 这就是日志里
    // 打开本色后 22 个平均色一模一样、只有最后 4 个变了的由来。
    //
    // 现在改成动 m_filter_shift / y_filter_shift：这两个是「在自身中性滤片上再加多少
    // CC」的增量，digest() 不碰它们，印相时直接参与光谱计算（printing.cpp:100），
    // 而且都是 live 字段 —— 切换只重印相纸，不重冲负片。每支胶片要的偏移量就是
    // 「共用滤片 − 自己的滤片」，见 FILM_CAST_CC。
    //
    // 切换时只需作废缩略图缓存（换的是一整套颜色），主图由下面的 renderTick 管线重渲。
    val trueColorFirst = remember { booleanArrayOf(true) }
    LaunchedEffect(filmTrueColor) {
        if (trueColorFirst[0]) { trueColorFirst[0] = false; return@LaunchedEffect }
        synchronized(thumbLock) { thumbBase = emptyMap() }
        thumbCache = emptyMap()
        thumbReq++
        // [r19] 换挡时给一句人话：这个开关只写成「校色 / 原色」两个词，不说清它改了什么，
        // 用户只会看到颜色变暖变冷却不知道为什么。提示 4.5 秒后自动退场。
        if (colorHintMute[0]) colorHintMute[0] = false
        else status = if (filmTrueColor) "原色：所有胶片共用一套滤片，各片自身的色偏显现"
                      else "校色：各片按自己的中性滤片配平（彩扩机做法，互相接近）"
    }

    // [r49.3] 解码曲线：松手即重算，不用再去点「应用」。
    //
    // 原来这条曲线只有一个「应用」按钮，而且点了之后走的是**完整导入流程**
    // （重新解码文件 → 清缩略图 → 重置取景 → 重读 EXIF）。于是拖动滑杆时画面
    // 一动不动 —— 用户的原话就是「解码曲线好像没有效果」。更糟的是它连取景
    // 位置都一起清了，改一次曲线等于把构图重来一遍。
    //
    // 现在只重算这一条曲线：读回原片 → 套曲线 → 重开会话 → 重渲染。取景、配方、
    // EXIF、拍摄数据一概不动。缩略图那 34 张会跟着换一套（像素指纹变了），
    // 但不清 thumbBase —— 旧样片先顶着，新图渲完逐张覆盖，格子里不会先闪空。
    LaunchedEffect(sceneTick) {
        if (sceneTick == 0) return@LaunchedEffect
        // 导入正在跑：它会读**当前**的 sceneCurve 自己套一遍，这里再插一脚只会
        // release 掉它刚开的会话。等下一次松手即可。
        if (importBusy) {
            Diagnostics.log("scene", "导入进行中，本次曲线重算跳过（导入会带最新曲线）")
            return@LaunchedEffect
        }
        val eng0 = engine ?: run { status = "引擎未就绪"; return@LaunchedEffect }
        val u = srcUri ?: run { status = "还没有照片可应用"; return@LaunchedEffect }
        if (photoIsRaw) {
            status = "RAW 照片不支持解码曲线重算，请重新导入原片后调整"
            Diagnostics.log("scene", "跳过：RAW 没有可复算的 Java 侧像素")
            return@LaunchedEffect
        }
        val cfg = sceneCurve
        importBusy = true
        status = "正在按解码曲线重算…"
        // NonCancellable：连续松手时 LaunchedEffect 会取消上一轮，而上一轮可能正卡在
        // 「释放旧会话 → 开新会话」中间。半路被取消的话 session 就停在 0，主图再也不会
        // 更新。这里让它把手上的事做完，新一轮在闸门上排队即可（松手频率本来就低）。
        withContext(Dispatchers.Default + kotlinx.coroutines.NonCancellable) {
            try {
                val px0 = decodePhotoToFloat(ctx, u, eng0) ?: throw IllegalStateException("解不开原片")
                val px = if (cfg.isIdentity) px0
                         else Triple(SceneCurve.apply(px0.first, cfg), px0.second, px0.third)
                // 「原图」始终是未套曲线的原片
                photoBmp = makeThumb(px0.first, px0.second, px0.third, 1600, false)
                photoData = px
                val small = downsampleFloat(px.first, px.second, px.third, ThumbStore.SRC_EDGE)
                val newKey = photoFingerprint(small.first, small.second, small.third)
                if (newKey != thumbPhotoKey) {
                    thumbPhotoKey = newKey
                    thumbReq++
                    runCatching { ThumbStore.prune(ctx, newKey) }
                }
                thumbSrc = small
                val s = withEngineGate(60000L, "scene open") {
                    if (session != 0L) { runCatching { eng0.sessionRelease(session) }; session = 0L }
                    eng0.open(px.first, px.second, px.third, 3, "{\"preview_long_edge\":1280}")
                } ?: 0L
                if (s == 0L) throw IllegalStateException("打开图片失败：${eng0.lastError()}")
                session = s
                sceneApplied = cfg
                Diagnostics.log("scene", "重算 ev=${cfg.ev} sh=${cfg.shadow} hi=${cfg.highlight} key=$newKey")
                val b = renderWithHeal(eng0, s, "scene")
                if (b != null) {
                    previewBase = b
                    renderedEv = exposureEv
                    status = if (cfg.isIdentity) "解码曲线已复位（与原片一致）" else "解码曲线已应用"
                } else {
                    status = "解码曲线重算失败，请通过「诊断」导出日志"
                }
            } catch (t: Throwable) {
                status = "解码曲线应用失败：${t.message}"
                Diagnostics.log("scene", "重算失败: ${t.message}")
            } finally { importBusy = false }
        }
    }

    // visibleStock 必须进 key（r146）：缩略图只渲"屏幕上这一组"，切系列换的是这一组，
    // 不进 key 的话缩略图永远不会跟着换，格子一片空白。
    LaunchedEffect(section, thumbSrc, thumbPhotoKey, importBusy, filmVariant, printVariant, filmTrueColor, visibleStock) {
        val ts = thumbSrc; val eng = engine; val pk = thumbPhotoKey
        if (ts != null && eng != null && !importBusy) {
            withContext(Dispatchers.Default) {
                // [r49.3] 「让位主渲染」以前是**一次性**的：缩略图渲染撞上主渲染就整组退出
                // （renderThumbs 里 pendingFresh → break），而这个 effect 的 key 又不会再变，
                // 于是那几格一直空到用户下次切胶片/相纸为止 —— 用户的话是「缩略图不渲染」。
                // 冷启动分享最容易撞上：导入的首帧和缩略图几乎同时排队。
                //
                // 现在最多补 4 轮、每轮隔 1.2 s，缺多少渲多少；集齐（或重试用尽）就停。
                // 判定"缺"用的是**当前这一组**的 key，不是 thumbBase 的总张数 ——
                // 另一组（胶片页 26 / 相纸页 8）张数不同，不能混着算。
                fun missingNow(): Int = thumbNeed(section, filmVariant, printVariant).count { v ->
                    val k = if (section == 0) "${v.id}@$printVariant" else "$filmVariant@${v.id}"
                    thumbBase[k] == null
                }
                repeat(4) { attempt ->
                    if (!isActive) return@withContext
                    runCatching { renderMissingThumbs(eng, ts, pk, section, filmVariant, printVariant) }
                    val miss = missingNow()
                    if (miss == 0) return@withContext
                    if (attempt < 3) {
                        Diagnostics.log("thumb", "还缺 $miss 格（section=$section 第${attempt + 1}轮），1200ms 后补渲")
                        delay(1200L)
                    } else {
                        Diagnostics.log("thumb", "补渲 4 轮后仍缺 $miss 格（section=$section），等下次切换再试")
                    }
                }
            }
        }
    }

    // ===== [r38] 缩略图套 Layer 2：thumbBase（引擎原样）→ thumbCache（显示用）=====
    //
    // 之前的取舍是"缩略图不调色，省掉十几张图的一次调色"。代价是：调完之后看胶片条，
    // 格子里还是没调过的颜色 —— 而用户正是靠这几格挑胶片，等于给了一张错样片。
    //
    // 现在补齐，但不是每帧都补：几十张小图（256 长边）合起来和一张预览同量级，
    // 每帧算一遍会和用户真正在看的主图抢 CPU。所以停手 250 ms 后才算一轮；
    // 拖动期间 tone 一直在变，effect 不停重启，实际上不会跑。
    // 已经按同一个 tone 算过的格子直接复用（切 tab 时只补新来的那几张）。
    var thumbTone by remember { mutableStateOf<Layer2.Cfg?>(null) }
    LaunchedEffect(thumbBase, tone) {
        val baseMap = thumbBase
        if (baseMap.isEmpty()) {
            if (thumbCache.isNotEmpty()) thumbCache = emptyMap()
            thumbTone = null
            return@LaunchedEffect
        }
        // 没调色：直接拿引擎原样当显示图，一份内存、零计算
        if (tone.isIdentity) { thumbCache = baseMap; thumbTone = tone; return@LaunchedEffect }
        val prev = thumbCache
        val prevOk = thumbTone == tone
        if (prevOk && baseMap.keys.all { prev[it] != null }) return@LaunchedEffect
        delay(250)
        val conv = withContext(Dispatchers.Default) {
            baseMap.mapValues { (k, b) ->
                (if (prevOk) prev[k] else null) ?: Layer2.apply(b, tone)
            }
        }
        // [r49.2] 用 baseMap **打底**再盖调色结果。
        // 以前是 `thumbCache = conv`：只要某一轮 conv 还没算完、或者算的过程中被打断，
        // 显示层就整片清空 —— 格子里什么都不剩，看着就是"胶片和相纸的小预览没有了"。
        // baseMap 本来就是引擎刚出的成片（只是没调色），拿它顶着永远比空着对：
        // 用户看到的是一张正确的冲洗结果，而不是一块空片位。
        thumbCache = baseMap + conv
        thumbTone = tone
    }

    // [r104] 删掉一行 `val eng = engine`：r49.3 把会话读取改成「延时之后」之后，
    // 这个提前捕获的引用就再没人用了（renderTick 那条 effect 里重新读 `engine` 和
    // `session`）。留着它只会让下一个读这段的人以为"这里有个快照"。
    // 去抖渲染：快速连续切换胶片/相纸时合并为最后一次渲染，避免每次 setParams(400-1500ms) 堆积卡顿
    LaunchedEffect(renderTick, filmVariant, printVariant, formatIdx, antihalationRemoved, filmTrueColor) {
        // [r49.3] 会话要在**延时之后**再读。这 250 ms 里可能刚发生过一次
        // 「解码曲线重算」或「导入」—— 它们会 release 旧会话再开新的，
        // 而启动时捕获的那个句柄此时已经失效，渲上去就是失败甚至崩在 native 里。
        delay(250)
        val sess = session
        val e = engine
        // 导入 / 场景重算正在进行：它们结束时会用最新参数自己渲一遍，这里让位，
        // 免得两条线程抢同一把引擎闸门
        if (sess != 0L && e != null && !importBusy) {
            withContext(Dispatchers.Default) {
                // 卡死不再"打到死"：分级自救会逐级剥参数重试，直到能出图，
                // 并且把"哪一级开始能出图"写进日志（这就是二分定位）。
                // [r105] evUsed 要在渲染前取：buildDelta 读的就是此刻的 exposureEv，
                // 记对了差值才能归零（记错了 EV 滑杆会一直挂着一层假的亮度）。
                val evUsed = exposureEv
                val b = renderWithHeal(e, sess, "change")
                if (b != null) { previewBase = b; renderedEv = evUsed }
                // 主渲染完成后补渲被让位中断的缩略图
                thumbSrc?.let { ts -> renderMissingThumbs(engine ?: e, ts, thumbPhotoKey, section, filmVariant, printVariant) }
            }
        }
    }

    // ===== r14 界面骨架：整幅画面 + 刊头顶栏 + 可拖拽的暗房控制台 =====
    //
    // 旧版是 Column 三等分：顶栏 52 / 预览（weight 1）/ 固定 320dp 卡片 + 56dp 工具条。
    // 三个问题：① 控制区永远是同一块面积，看片时也占着 40% 屏幕；② 顶栏里「冲洗/编辑」
    // 与下面板的分段控件是两份一模一样的切换；③ 底栏三个按钮把「导出」挤到最右，右手
    // 拇指最难够到的位置放的是最高频的动作。
    //
    // 新版把控制层做成一块**可以拖动的控制台**，浮在画面之上：
    //   · 预览独占整幅，顶栏浮在最上面（只剩刊头 + 导入/相册/诊断）；
    //   · 控制台三档：收起 / 半开（默认）/ 全开，可拖、可点把手切换；
    //   · 收起时只剩片名、重置/更多和导出 —— 看片时屏幕上几乎什么都没有；
    //   · 导出从最右的角落移到控制台右上（拇指自然落点），重置/更多收成图标。
    // 所有状态与回调一字未改，只换了摆放方式。
    var showMore by remember { mutableStateOf(false) }
    // [r171.9.98] 开源组件实验室：所有接入的开源项目都从这里开关与调参。
    var showOssLab by remember { mutableStateOf(false) }
    var ossState by remember { mutableStateOf(OssPrefs.load(ctx)) }
    var ossLibRev by remember { mutableIntStateOf(OssLibrary.value()) }
    val ossImported by remember(ossLibRev) { mutableStateOf(SpectralImports.list(ctx)) }
    val ossPaperBands by remember(ossState, ossLibRev) {
        mutableStateOf(
            if (ossState.paperEnabled && ossState.selectedPaperId.isNotBlank())
                ExternalPaperStore.list(ctx).firstOrNull { it.id == ossState.selectedPaperId }?.bands
            else null
        )
    }
    fun onOssLibraryChange() { ossLibRev++ }
    LaunchedEffect(ossState.fontMode, ossState.shitsukan) {
        OssFont.mode.value = ossState.fontMode
        FotoFilmDiffusion.shitsukanAllowed = ossState.shitsukan
    }
    LaunchedEffect(ossState.depthModel) {
        DepthBokehProcessor.preferredModel = OssPrefs.depthModelAsset(ossState.depthModel)
        // 99 MB 的 DA-V2 首次 mmap + Interpreter 构建在 CPU 上要数秒，绝不能占主线程
        launch(Dispatchers.IO) { DepthBokehProcessor.warmup(ctx.applicationContext) }
    }
    /** 开源色彩后处理：只有任一色彩开关打开时才分配新 Bitmap；导出走原分辨率行带。 */
    fun ossGrade(b: Bitmap, fullRes: Boolean = false): Bitmap =
        if (OssColorLab.active(ossState, ossImported, ossPaperBands))
            OssColorLab.apply(ctx, b, ossState, ossImported, fullRes, ossPaperBands)
        else b

    // [r171.9.105] 深度虚化：与相机页共用同一全局深度模型单例，照片编辑链路有独立离屏
    // OglBokehProcessor。预览异步算以免卡 UI，导出在后台线程同步算，保证预览与成品一致。
    val ossScope = rememberCoroutineScope()
    var depthBokehSeq by remember { mutableIntStateOf(0) }
    // 点选对焦准星只在点下后的短暂反馈期出现，随即自行淡出，不长期占画面
    var depthReticleVisible by remember { mutableStateOf(false) }
    // 舞台与照片的真实视觉矩形（含 graphicsLayer 缩放/平移），点选对焦按所见即所得映射
    val focusBounds = remember { FocusBoundsState() }

    // [r171.9.100] 三处开源面板共享状态：引擎一、引擎二、更多页任一处改动，
    // 都立刻按未后处理的预览底图重合成，不重跑整条引擎渲染链。
    var ossRev by remember { mutableIntStateOf(0) }
    var fotuJumpLens by remember { mutableIntStateOf(0) }
    var previewRaw by remember { mutableStateOf<Bitmap?>(null) }
    // 同一张底图 + 同一套开源参数只跑一次深度虚化；避免预览链路重复触发时
    // 反复把 99 MB 深度模型 + 离屏 PSF 叠到 Vulkan 渲染上（导出失败的主因之一）。
    var depthBokehLastSrc by remember { mutableStateOf<Bitmap?>(null) }
    var depthBokehLastSig by remember { mutableStateOf("") }
    var depthBokehLastResult by remember { mutableStateOf<Bitmap?>(null) }
    var depthBokehInFlight by remember { mutableStateOf(false) }
    fun setPreview(b: Bitmap) {
        val stNow = ossState
        val sig = "$stNow|$depthBokehSeq|$ossLibRev"
        val samePending = depthBokehLastSrc === b && depthBokehLastSig == sig
        previewRaw = b
        if (samePending && depthBokehInFlight) return
        val graded = ossGrade(b, fullRes = false)
        preview = graded
        if (!stNow.depthBokeh || DepthBokehGuard.busy) return
        if (samePending) {
            depthBokehLastResult?.let { if (!it.isRecycled) preview = it }
            return
        }
        depthBokehLastSrc = b
        depthBokehLastSig = sig
        depthBokehLastResult = null
        depthBokehInFlight = true
        DepthProgressUi.busy = true
        DepthProgressUi.progress = 0.04f
        val mySeq = ++depthBokehSeq
        val expectedMs = when (stNow.depthModel) {
            OssPrefs.DEPTH_ANYTHING_V2_BASE -> 22000L
            OssPrefs.DEPTH_ANYTHING_V2 -> 2600L
            else -> 1200L
        }
        val ticker = ossScope.launchDepthProgressTicker(expectedMs) { DepthProgressUi.progress = it }
        ossScope.launch(Dispatchers.IO) {
            if (DepthBokehGuard.busy) {
                withContext(Dispatchers.Main) {
                    ticker.cancel()
                    DepthProgressUi.progress = 0f
                    DepthProgressUi.busy = false
                    depthBokehInFlight = false
                    depthBokehLastSrc = null
                }
                return@launch
            }
            val res = runCatching {
                DepthBokehProcessor.warmup(ctx.applicationContext)
                DepthBokehProcessor.forPhotos(ctx).applyHighQualityBokeh(
                    null, graded, stNow.depthFocusX, stNow.depthFocusY, stNow.depthAperture
                )
            }.getOrNull()
            withContext(Dispatchers.Main) {
                ticker.cancel()
                DepthProgressUi.progress = 1f
                DepthProgressUi.busy = false
                depthBokehInFlight = false
                launch { delay(420); DepthProgressUi.progress = 0f }
                if (res == null) {
                    depthBokehLastSrc = null
                    return@withContext
                }
                if (mySeq == depthBokehSeq && preview === graded) {
                    preview = res
                    depthBokehLastResult = res
                    Diagnostics.log(
                        "oss",
                        "深度虚化预览已更新 · 焦点(%s,%s) · %s · f/%s".format(
                            Locale.US,
                            "%.2f".format(Locale.US, stNow.depthFocusX),
                            "%.2f".format(Locale.US, stNow.depthFocusY),
                            DepthBokehProcessor.modelStatus(),
                            "%.1f".format(Locale.US, stNow.depthAperture),
                        )
                    )
                }
            }
        }
    }
    fun onOssChange(next: OssState) {
        val modelChanged = next.depthModel != ossState.depthModel
        ossState = next
        ossRev++
        // 切换深度模型后立即按新模型重算虚化，不用等下一次改参数
        if (modelChanged && next.depthBokeh) {
            DepthBokehProcessor.preferredModel = OssPrefs.depthModelAsset(next.depthModel)
            ossScope.launch(Dispatchers.IO) {
                DepthBokehProcessor.warmup(ctx.applicationContext)
                withContext(Dispatchers.Main) {
                    depthBokehSeq++
                    previewRaw?.let { setPreview(it) }
                }
            }
        }
    }
    fun onDepthBokehRefresh() {
        depthBokehSeq++
        val raw = previewRaw ?: return
        setPreview(raw)
    }

    /** 照片上点选 / 拖动准星：commit=false 只挪准星，抬手才跑一次深度分析。 */
    fun setDepthFocus(u: Float, v: Float, commit: Boolean) {
        val cu = u.coerceIn(0f, 1f)
        val cv = v.coerceIn(0f, 1f)
        val next = ossState.copy(
            depthFocusX = cu, depthFocusY = cv,
            depthTapFocus = true,
        )
        depthReticleVisible = true
        if (commit) {
            DepthProgressUi.busy = true
            onOssChange(next)     // ossRev++ → setPreview → 深度模型按新焦点重算一次
            OssPrefs.save(ctx, next)
        } else {
            ossState = next
        }
    }
    fun applyOssPaper(p: ExternalPaper) {
        if (FotufilmCatalog.film(p.filmId)?.id == p.filmId) {
            fotuCfg = fotuCfg.copy(
                filmId = p.filmId,
                exposureEv = p.exposureEv,
                printCorrection = p.contrast,
                grain = p.grain.coerceIn(0f, 3f),
                halation = p.halation.coerceIn(0f, 3f),
            )
        }
        ossRev++
        status = "已应用相纸包：${p.name}"
    }
    // [r171.9.28] 引擎选择表：这是"使用习惯"，和照片/配方都无关，放「更多」第一格。
    var showEngine by remember { mutableStateOf(false) }
    // [r171.9.52] 捐赠：更新后首次进入弹一次（按 versionCode），更多表里常驻入口。
    val ctxHere = LocalContext.current
    var showDonate by remember { mutableStateOf(shouldShowDonate(ctxHere)) }
    var showDonateSheet by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    // 第 2 轮规格 §2.2：固定三档 PEEK 0.14 / HALF 0.46 / FULL 0.88。
    // 默认档：h/w > 1.1（竖图）→ PEEK，横图/方图 → HALF。
    val sheetFrac = remember {
        Animatable(if (preview?.let { it.height > it.width * 1.1f } == true) 0.14f else 0.46f)
    }
    val layFrac = remember {
        Animatable(if (preview?.let { it.height > it.width * 1.1f } == true) 0.14f else 0.46f)
    }
    // 第一次进来把手是琥珀色的（"这里可以拖"），动过一次就变回普通白
    var sheetHint by remember { mutableStateOf(true) }
    val sheetScope = rememberCoroutineScope()

    // 已导出胶片条数：给"更多"里的入口显示数量；每次导出后由导出线程 +1
    LaunchedEffect(exportsTick) {
        exportsCount = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { ExportStore.load(ctx).size }.getOrDefault(0)
        }
    }

    // 状态提示自动退场：成功类 4.5s 后消失，免得一条"冲洗完成"永远压在画面上；
    // 失败/卡死类保留，因为那就是用户需要读到的东西。
    LaunchedEffect(status) {
        val s = status
        if (s != null && !(s.contains("失败") || s.contains("卡死") || s.contains("未完成"))) {
            delay(4500)
            if (status == s) status = null
        }
    }

    // ===== [r33] Layer 2：引擎出图 → 调色 → 显示 =====
    //
    // 这一段是整页「影调」的引擎：只要 previewBase 或参数变了，就重跑一遍。
    //
    // delay(16) 是必要的，不是凑数 —— 拖滑杆时 onValueChange 每帧都在改 tone，
    // 没有这个下限，每次改都会起一轮全图处理，几轮叠在一起反而更卡（它们互相抢 CPU）。
    // 16 ms 刚好一帧：用户看到的是「跟手」，而不是「一卡一卡地追手」。
    // [r38] 调色耗时的实测值与「拖动期降档」。
    //
    // 1280 长边上一帧 apply16 大约 20–30 ms，而拖动时参数每 16 ms 变一次 —— 算得慢的
    // 机器上会出现"上一帧还没算完，下一帧又来了"。旧代码对此只能干看着：协程被取消，
    // 但已经跑起来的 CPU 循环不会中途停下，于是好几帧的计算叠在一起抢同一个 CPU，
    // 越拖越顿。现在三层处理：
    //   ① 实测每帧耗时，慢于 26 ms（不到 38 fps）就把下一帧降到半分辨率（隔行隔列），
    //      画面糊一档但跟手；快于 12 ms 再升回全分辨率；
    //   ② 松手（ToneTab 的 onCommit）时强制出一次全分辨率，用户最后看到的一定是清晰的；
    //   ③ 过期帧自己在行循环里退出（apply16 的 cancel 回调），不再白算。
    val toneMs = remember { java.util.concurrent.atomic.AtomicLong(0L) }
    var toneFast by remember { mutableStateOf(false) }         // 拖动期降档标志
    var toneSettle by remember { mutableIntStateOf(0) }        // 松手信号（+1 → 本轮全分辨率）
    var toneSettleReq by remember { mutableStateOf(false) }
    // 当前"该被算的是哪一帧"的令牌：换令牌即作废旧帧
    val toneToken = remember { java.util.concurrent.atomic.AtomicReference<Any?>(null) }

    // [r94] 什么算"一次改动"：一次引擎参数提交（renderTick）、一次调色松手（toneSettle）、
    // 一次解码曲线应用（sceneTick）。后两者不走引擎重渲，但它们改的同样是配方 ——
    // 不记就撤不回来。滑杆拖动期间不提交（各页都是 onValueChangeFinished 才 ++），
    // 所以一次拖动 = 一步，不会拖出几十步。放在这里而不是上面，只因为 toneSettle
    // 是局部声明：局部函数/状态只能被它**之后**的代码引用。
    LaunchedEffect(
        renderTick, toneSettle, sceneTick, filmVariant, printVariant,
        formatIdx, antihalationRemoved, filmTrueColor,
    ) {
        if (System.currentTimeMillis() < histSilentUntil[0]) return@LaunchedEffect
        pushHistory()
    }

    // [r171.9.30] FotoFilm 的画布。
    //
    // 它不走 Deyva 的 session/引擎，也不套 Layer2 影调 —— FotoFilm 的模型里
    // 曝光/光源是**胶片之前**的事，再叠一层曲线就是第二套冲洗。
    // 所以这里直接把源图按档案帧冲一遍，再缩到屏幕尺寸当预览。
    //
    // [r171.9.61] 调色板实时预览：把「底片」和「分级」拆成两条线。
    //   ① 底片：三段调色以外的参数变化 → 宿主冲一张**去掉分级**的成片（fotuBasePreview）。
    //      源图按 uri 缓存，不再每次参数变化都重解一遍。
    //   ② 分级：调色板只动那九个数 → 不碰宿主，在底片上查 3×256 查找表（分段是逐通道
    //      一维函数，与宿主 pow 同式）。1280 长边一帧约十几毫秒，拖到哪亮到哪。
    //   ③ 精确：分层之后还会叠东西（胶片强度 / 边框 / 片边 / 日期 / 水印 / 选区）时，
    //      松手 240 ms 后由宿主重冲一枚精确成片盖回来；纯画面（最常见）查表即精确。
    val fotuBaseCfg = remember(fotuCfg) { FotoFilmGrade.withoutGrade(fotuCfg) }
    val fotuGradePacked = remember(fotuCfg) { FotoFilmGrade.packed(fotuCfg)?.toList() }
    val fotuGradeEncoded = fotuCfg.gradeEncoded
    var fotuBasePreview by remember { mutableStateOf<Bitmap?>(null) }
    var fotuPreviewRev by remember { mutableIntStateOf(0) }
    var fotuSrcCache by remember { mutableStateOf<Bitmap?>(null) }
    var fotuSrcCacheUri by remember { mutableStateOf<Uri?>(null) }
    val fotuGradeWork = remember { arrayOfNulls<Bitmap>(1) }
    val fotuGradeToken = remember { java.util.concurrent.atomic.AtomicReference<Any?>(null) }
    val fotuBaseToken = remember { java.util.concurrent.atomic.AtomicReference<Any?>(null) }
    val fotuPreciseToken = remember { java.util.concurrent.atomic.AtomicReference<Any?>(null) }

    // ① 底片：非分级参数（或换图）→ 宿主出图。去掉了分级，所以拖调色板不会进这里。
    //   关键：不要拿 previewBase 当 key（本条根本不用它的内容）—— 以前引擎一每渲完一帧
    //   就让这条整帧重冲一次，同一次导入白跑两遍 CPU 宿主，还和引擎一并发抢内存。
    //   importBusy 期间整条让位，等引擎一会话建好再开跑。
    LaunchedEffect(engineKind, fotuBaseCfg, srcUri, importBusy) {
        if (engineKind != EngineKind.FOTU) return@LaunchedEffect
        if (importBusy) return@LaunchedEffect
        val token = Any()
        fotuBaseToken.set(token)
        val uri = srcUri ?: run {
            fotuBasePreview = null
            preview = null
            toneHist = null
            return@LaunchedEffect
        }
        val cfgNow = fotuBaseCfg
        delay(60)
        if (fotuBaseToken.get() !== token || engineKind != EngineKind.FOTU) return@LaunchedEffect
        status = "FotoFilm 正在冲洗…"
        val src = withContext(Dispatchers.IO) {
            val cached = fotuSrcCache
            if (cached != null && !cached.isRecycled && fotuSrcCacheUri == uri) cached
            else {
                val fresh = decodeFotuSource(ctx, uri, maxEdge = FOTU_PREVIEW_EDGE)
                if (fresh != null) {
                    if (cached != null && cached !== previewBase && cached !== preview && !cached.isRecycled) {
                        runCatching { cached.recycle() }
                    }
                    fotuSrcCache = fresh
                    fotuSrcCacheUri = uri
                }
                fresh
            }
        }
        if (fotuBaseToken.get() !== token || engineKind != EngineKind.FOTU) return@LaunchedEffect
        if (src == null) {
            status = "FotoFilm：读不到这张图"
            return@LaunchedEffect
        }
        val t0 = System.currentTimeMillis()
        // 预览长边直接锁 1400（与画布一致）：宿主按 maxEdge 出图，不再"渲 1600 再缩 1400"。
        val out = withContext(Dispatchers.Default) { FotufilmEngine.render(ctx, src, cfgNow, FOTU_PREVIEW_EDGE) }
        if (fotuBaseToken.get() !== token || engineKind != EngineKind.FOTU) {
            out?.recycle()
            return@LaunchedEffect
        }
        if (out == null) {
            status = "FotoFilm 冲洗失败：" + (FotufilmEngine.lastError ?: "未知原因")
            Diagnostics.log("fotu", "预览失败：${FotufilmEngine.lastError}")
            return@LaunchedEffect
        }
        Diagnostics.log("fotu", "预览 ${out.width}x${out.height} 用 ${System.currentTimeMillis() - t0} ms 胶片=${cfgNow.filmId}")
        fotuBasePreview = out
        status = "FotoFilm · " + (FotufilmCatalog.film(fotuCfg.filmId)?.name ?: fotuCfg.filmId)
    }

    // ② 分级：九个数一变立刻在底片上查表（无防抖），拖动期间每帧十几毫秒。
    LaunchedEffect(engineKind, fotuBasePreview, fotuGradePacked, fotuGradeEncoded) {
        if (engineKind != EngineKind.FOTU) return@LaunchedEffect
        val base = fotuBasePreview ?: return@LaunchedEffect
        if (fotuGradePacked == null) {
            setPreview(base)
            fotuPreviewRev++
            return@LaunchedEffect
        }
        val token = Any()
        fotuGradeToken.set(token)
        val cfgSnap = fotuCfg
        val res = withContext(Dispatchers.Default) {
            val out = FotoFilmGrade.applyPreview(base, cfgSnap, fotuGradeWork[0]) {
                fotuGradeToken.get() !== token
            }
            if (out != null) fotuGradeWork[0] = out
            out
        }
        if (res == null || fotuGradeToken.get() !== token) return@LaunchedEffect
        setPreview(res)
        fotuPreviewRev++
    }

    // ③ 精确：分级之后再叠了东西（强度 / 边框 / 片边 / 日期 / 水印 / 选区）时，
    //    松手后由宿主整帧重冲一枚带分级的成片盖回；拖的过程先看查表近似。
    LaunchedEffect(engineKind, fotuCfg, srcUri, importBusy) {
        if (engineKind != EngineKind.FOTU || importBusy) return@LaunchedEffect
        if (FotoFilmGrade.isNeutral(fotuCfg) || FotoFilmGrade.plainOutput(fotuCfg)) return@LaunchedEffect
        val uri = srcUri ?: return@LaunchedEffect
        val token = Any()
        fotuPreciseToken.set(token)
        delay(240)
        if (fotuPreciseToken.get() !== token || engineKind != EngineKind.FOTU) return@LaunchedEffect
        val cfgSnap = fotuCfg
        val src = withContext(Dispatchers.IO) {
            val cached = fotuSrcCache
            if (cached != null && !cached.isRecycled && fotuSrcCacheUri == uri) cached
            else decodeFotuSource(ctx, uri, maxEdge = FOTU_PREVIEW_EDGE)
        } ?: return@LaunchedEffect
        if (fotuPreciseToken.get() !== token || engineKind != EngineKind.FOTU) return@LaunchedEffect
        val out = withContext(Dispatchers.Default) { FotufilmEngine.render(ctx, src, cfgSnap, FOTU_PREVIEW_EDGE) }
        if (fotuPreciseToken.get() !== token || engineKind != EngineKind.FOTU) {
            out?.recycle()
            return@LaunchedEffect
        }
        if (out == null) return@LaunchedEffect
        setPreview(out)
        fotuPreviewRev++
        status = "FotoFilm · " + (FotufilmCatalog.film(fotuCfg.filmId)?.name ?: fotuCfg.filmId)
    }

    LaunchedEffect(previewBase, renderRaw, toneSettle, engineKind) {
        // FotoFilm 有自己的一条画布链（下面那个 effect），这一条不能抢：
        // 否则每次参数变化它都会把 preview 覆盖回 Deyva 的那一帧。
        if (engineKind == EngineKind.FOTU) return@LaunchedEffect
        val base = previewBase
        if (base == null) { preview = null; toneHist = null; return@LaunchedEffect }
        // [r171.9.62] 连续拖动的实时性：原先 tone 是 effect 的 key，每 16 ms 一个新参数
        // 就重启协程并立刻换令牌，上一轮还没算完就被判过期 —— 拖动期间画面冻住，松手才跳。
        // 现在改成一条常驻 collect：一轮算完再去取最新参数（conflate 合并中间态），
        // 因此拖动中也能持续出帧；只有底片/引擎/松手信号变化才重建这条链。
        snapshotFlow { tone }.conflate().collect { toneNow ->
            val me = Any()
            toneToken.set(me)
            delay(16)
            if (toneNow.isIdentity) {
                setPreview(base)
                toneHist = withContext(Dispatchers.Default) { Layer2.histogram(base) }
                // 回到"没调色"就等于回到了 8 bit 原图的零成本路径，降档状态要一起清掉，
                // 否则下次刚拖第一下就出半分辨率，看着像坏了
                toneFast = false
                return@collect
            }
            // 松手那一轮强制全分辨率；其余时候沿用上一帧的实测结论
            val forceFull = toneSettleReq
            toneSettleReq = false
            val step = if (toneFast && !forceFull) 2 else 1
            val raw = renderRaw
            val t0 = System.nanoTime()
            val r: Pair<Bitmap, Layer2.Hist>? = withContext(Dispatchers.Default) {
                // 16 bit 优先；帧对不上（换图、渲染失败、自愈换了 session）就退回 8 bit。
                val out = if (raw != null && raw.w == base.width && raw.h == base.height)
                    Layer2.apply16(raw.px, raw.w, raw.h, toneNow, step) { toneToken.get() !== me }
                else null
                // 只有底片/引擎变了才会过期；参数更新已被 conflate 合并，不会白算。
                if (out == null && toneToken.get() !== me) return@withContext null
                val b = out ?: Layer2.apply(base, toneNow)
                b to Layer2.histogram(b)
            }
            if (r == null) return@collect          // 过期帧：不更新画面，也不动降档状态
            val ms = (System.nanoTime() - t0) / 1_000_000
            toneMs.set(ms)
            setPreview(r.first)
            toneHist = r.second
            // 迟滞：慢才降、明显快了才升，避免在阈值附近来回跳（每跳一次画面清晰度都会变）
            if (step == 1 && ms > 26) toneFast = true
            else if (step == 2 && ms < 12) toneFast = false
        }
    }

    // [r171.9.100] 开源面板任一开关 / 参数变化：立刻按当前预览底图重合成，
    // 不重跑胶片引擎、不打断正在拖动的影调曲线。
    LaunchedEffect(ossRev) {
        if (ossRev == 0) return@LaunchedEffect
        val raw = previewRaw ?: return@LaunchedEffect
        setPreview(raw)
    }

    // ---- 真 HDR 预览（r149.8）----
    //
    // 用户要的是**真 HDR**：高光能真的比界面白更亮，和导出的 Ultra HDR 一致，
    // 不是 8bit 模拟。做法只有一条：RGBA_F16 + scRGB 位图（值可 >1.0）+ 把窗口
    // 切到 COLOR_MODE_HDR。三者缺一不可 —— 只有 F16 而不切窗口，>1 的值会被
    // SDR 合成压回 1.0；只有窗口而位是 8bit，则没有可发光的像素。
    //
    // r149.7 曾因误判把这条路砍成 8bit：当时拿 `getPixel()` 比较 F16 与 SDR 位图，
    // 看到 30→3 以为 F16 偏暗 10×。其实 getPixel() 对 scRGB F16 返回**线性值**
    // （30 的 sRGB 0.118 → 线性 0.013 → ×255=3），对 SDR 返回 sRGB 编码值 —— 两者
    // 不同域，30→3 恰好是标准 sRGB→线性转换，F16 位图一直是**正确的**。
    //
    // F16 位图的生成已修好（direct buffer，见 hdrLookHdr），曲线与导出共用
    // GAIN_ANCHORS，所以预览和导出是同一条 HDR 曲线。切窗口失败/F16 建不出来时
    // 才退回 8bit 模拟，绝不把预览弄黑。
    var hdrPanel by remember { mutableStateOf(false) }
    var hdrPrevMode by remember { mutableIntStateOf(ActivityInfo.COLOR_MODE_DEFAULT) }
    LaunchedEffect(preview, previewHdr) {
        val src = preview
        if (!previewHdr || src == null) {
            if (hdrPanel) { LtHdr.exit(ctx as? Activity, hdrPrevMode); hdrPanel = false }
            hdrPreviewBmp = null
            return@LaunchedEffect
        }
        // r151：走**和导出完全相同**的管线 —— SDR 主图原样 + gain map，
        // 让系统硬件 Canvas 在 HDR 窗口里自动提亮高光。不再用 F16 重算整张图
        // （那条路把中低调也改了，预览暗部死黑、和导出对不上）。
        val hdr = withContext(Dispatchers.Default) { UltraHdrJpeg.attachGainMap(src) }
        if (hdr != null) {
            if (!hdrPanel) {
                hdrPrevMode = LtHdr.prevMode(ctx as? Activity)
                // 主界面 SDR UI 为主 + 小块 HDR 照片：headroom 1.5（官方 mixed 建议）
                hdrPanel = LtHdr.supported(ctx) && LtHdr.enter(ctx as? Activity, 1.5f)
            }
            if (hdrPanel) { hdrPreviewBmp = hdr; return@LaunchedEffect }
            if (!hdr.isRecycled) hdr.recycle()
        }
        // 兜底：只有真切不进 HDR 才退回 8bit 模拟
        if (hdrPanel) { LtHdr.exit(ctx as? Activity, hdrPrevMode); hdrPanel = false }
        hdrPreviewBmp = withContext(Dispatchers.Default) { UltraHdrJpeg.hdrLook(src) }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (hdrPanel) { LtHdr.exit(ctx as? Activity, hdrPrevMode); hdrPanel = false }
        }
    }

    // [r129] 底色从 Dv.root 改成 Dv.stage。
    //
    // Scaffold 的 pad 里含着系统栏那两条 inset，而内容被 .padding(pad) 往下让开 ——
    // 于是**状态栏那一条露出来的正是 Scaffold 的底色**，不是底衬照片、也不是舞台纸。
    // 窗口级的状态栏色是 SysBar.light = Dv.stage（#EDE8DF），Scaffold 却是 Dv.root
    // （#F3EFE7）：差 6 个色阶，屏幕上就是横贯顶部的一条分割线。用户的原话是
    // 「顶栏和系统状态栏那里有个分割线，两个色块不一样」。
    //
    // 这一条底下永远没有别的东西（内容被 pad 让开了），所以它取纸色是唯一正确的解，
    // 顺带把底部导航栏那一条也一起接上。
    Scaffold(containerColor = Dv.stage) { pad ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(pad)) {
            val maxH = maxHeight
            val maxHPx = with(LocalDensity.current) { maxH.toPx() }
            // 第 2 轮规格 §2.2：控制台三个固定停靠档（相对屏高）
            val peekFrac = 0.14f
            val halfFrac = 0.46f
            // [第2轮裁定 F1] FULL 按「舞台顶 + 40dp 胶囊行 + 96dp 最小照片区」反解，
            // 不再写死 0.88（写死时控制台上沿低于舞台顶，照片被压成 70px 细条）。
            val statusBarH = pad.calculateTopPadding()
            val screenH = maxH + statusBarH
            // 状态栏 + TopBar 顶 8dp + TopBar 高 52dp + TopBar 底 8dp（本机 ≈108dp）
            val stageTop = statusBarH + 8.dp +
                with(LocalDensity.current) { maxOf(topH.toFloat(), 52.dp.toPx()).toDp() } + 8.dp
            val fullFrac = minOf(0.88f, 1f - (stageTop + 40.dp + 96.dp) / screenH)
            val docks = floatArrayOf(peekFrac, halfFrac, fullFrac)
            // 默认档：h/w > 1.1（竖图）→ PEEK，横图/方图 → HALF
            val portraitPreview = preview?.let { it.height.toFloat() > it.width.toFloat() * 1.1f } == true
            val defaultFrac: Float = if (portraitPreview) peekFrac else halfFrac
            fun dockIndex(f: Float): Int = when {
                f < (peekFrac + halfFrac) / 2f -> 0
                f < (halfFrac + fullFrac) / 2f -> 1
                else -> 2
            }
            val sheetSpring = spring<Float>(
                dampingRatio = 0.92f,
                stiffness = Spring.StiffnessMediumLow,
                visibilityThreshold = 0.0002f,
            )
            fun animTo(target: Float, vy: Float = 0f) {
                sheetScope.launch {
                    sheetFrac.animateTo(target, sheetSpring, initialVelocity = -vy / maxHPx)
                }
                sheetScope.launch { layFrac.animateTo(target, sheetSpring) }
            }
            // [第 38 轮] 首次布局与「换照片」落默认档；用户手动无极停好的位置必须保持，
            // 开关片边 / 改画幅 / 调任何参数都不再重置停靠高度（此前 overscanActive 与
            // formatIdx 在 key 里，一开片边就把控制台弹回默认档）。
            LaunchedEffect(srcUri) {
                sheetFrac.snapTo(defaultFrac)
                layFrac.snapTo(defaultFrac)
            }
            val sheetVt = remember { androidx.compose.ui.input.pointer.util.VelocityTracker() }
            val pxPerDp = with(LocalDensity.current) { 1.dp.toPx() }
            // [第 11 轮] 无极停：松手停在拖动到的任意高度，不再吸附 PEEK/HALF/FULL 三档；
            // 仅在上下限内钳制，避免橡胶余量把控制台留在边界外。
            val settleSheet: (Float) -> Unit = { _ ->
                val target = sheetFrac.value.coerceIn(peekFrac, fullFrac)
                sheetScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    sheetFrac.snapTo(target)
                    layFrac.snapTo(target)
                }
                sheetHint = false
            }
            // 点把手三档循环：PEEK → HALF → FULL → PEEK
            val toggleSheet: () -> Unit = {
                sheetHint = false
                animTo(docks[(dockIndex(sheetFrac.value) + 1) % 3])
            }
            // 拖动 1:1 + 边界余量 0.25× 橡胶阻尼；UNDISPATCHED 同步写入，不触发重组
            val dragSheet: (Float) -> Unit = { dy ->
                sheetHint = false
                val raw = sheetFrac.value - dy / maxHPx
                val damped = when {
                    raw < peekFrac -> peekFrac + (raw - peekFrac) * 0.25f
                    raw > fullFrac -> fullFrac + (raw - fullFrac) * 0.25f
                    else -> raw
                }
                val clamped = damped.coerceIn(peekFrac - 0.03f, fullFrac + 0.03f)
                sheetScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    sheetFrac.snapTo(clamped)
                    layFrac.snapTo(clamped)
                }
            }
            val collapsed by remember { derivedStateOf { sheetFrac.value < (peekFrac + halfFrac) / 2f } }
            // [r26] 打开诊断日志时顺手量一次当前成片的色相。
            // 导入那条只在换照片时打一次；用户要是"换了胶片再看绿"，就得有按需测一次的
            // 入口，否则为了拿一行日志还要重导一遍同一张照片。tag 里带当前胶片/相纸。
            //
            // [r106] 从顶栏搬进「更多」，所以写成这里的局部函数 —— 两个调用点都在
            // 这个 BoxWithConstraints 的作用域里，读的是同一份状态。
            fun openDiagnostics() {
                val cur = preview; val inBmp = photoBmp
                if (cur != null && inBmp != null) {
                    runCatching {
                        logColourPair("当前 $filmVariant/$printVariant", avgHueSat(inBmp), avgHueSat(cur))
                    }
                }
                showLog = true
            }
            // [r123.2] 面板高度不再在组合期算。见下面 Column 上的 Modifier.layout。
            // 「冲洗中」只在这两件事真的在进行时出现：某一步被标记为 active，或导入/重冲正在跑。
            // 旧的判定是 `progress.any { !it.done } && session != 0` —— 冷启动时那五步本来就
            // 一步都没跑过，于是 App 一打开就永远显示"冲洗中 · 解码"，进度条停在 0%。
            val busy = progress.any { it.active } || importBusy
            val doneN = progress.count { it.done }
            val washFrac by animateFloatAsState(
                if (progress.isEmpty()) 0f else doneN.toFloat() / progress.size,
                fluidSpec(reduceMotion), label = "washFrac")

            // [r109] 房间色。定义在这里而不是舞台里面，是因为台沿（画面与面板之间
            // 那条过渡带）也要用它 —— 两道渐变必须取同一个值，否则台面会和背景断开。
            val tintSrc = when {
                showOriginal -> photoBmp
                previewHdr && hdrPreviewBmp != null -> hdrPreviewBmp
                else -> preview
            }
            // [r122] 空状态从测试帧取色也是错的 —— 那会在地板上留一圈暖色晕。
            // 没有照片时，房间的光就是纸色。
            // 第 1 轮裁定 1.b：remember 里捕获 Dv.stage 会把色值钉死，加入 blend 作 key。
            val roomTint = remember(tintSrc, photoBmp, DvTheme.blend.value) {
                if (photoBmp == null) Dv.stage else photoTint(tintSrc)
            }            // [r110] 满屏底衬。放在最底层、铺满整屏 —— 包括顶栏和面板那两块。
            // 它取的是**已经冲好**的那一帧（previewBase），不是实时预览 preview：
            // 拖影调滑杆时 preview 每秒变 60 次，拿它做底衬等于每帧重建一次 22px 缩略图。
            // previewBase 一次冲洗只变一次，成本可以忽略，而且"房间的光"本来就该
            // 跟着成片走、不跟着手指走。
            val backdropSrc = when {
                // [r122] **没有照片时什么都不铺。**
                //
                // 这一行是"没导入照片，下方一片彩色斜纹"的根。空状态下引擎照旧
                // 会渲一张测试帧（`preview` 不为空，那是给缩略图热身用的），
                // 而底衬取的是 `previewBase ?: preview` —— 于是整屏铺着一张
                // 彩条测试图的倒影，从半透明的面板后面透出来。舞台上写着
                // "还没有照片"，面板里却是一片彩虹，两句话互相打架。
                //
                // 空状态就该是空的：舞台是纸，面板背后也是纸。
                photoBmp == null -> null
                showOriginal -> photoBmp
                else -> previewBase ?: preview
            }
            // [r115] 整屏色光底衬就是"玻璃背后的世界"：它已经是一张照片的放大
            // 模糊版（photoTint），所以玻璃透出来的是照片自己的颜色，不是一块死灰。
            // [r116] 底衬跟着舞台照片一起缩放平移 —— 玻璃里透出的内容
            // 因此会随手指移动，这是"透过去看"唯一的证据。
            // [r117] 底衬照片和舞台照片用**同一个矩形**：顶栏下沿到面板上沿。
            // 不同矩形的话，cover 的底衬与 fit 的舞台会在照片边界处错位，
            // 而底衬现在不模糊了 —— 错位会直接露出来。
            //
            // 顶栏高度靠实测（下面 Column 里 onSizeChanged），不写死：
            // 写死的话改一次顶栏高度，这里就静默错位一截。
            // [r119.2] 倒影的折痕必须**正好落在照片的下缘**上，否则一眼看穿是
            // 拼接。所以底衬必须知道舞台上下各让出了多少：topH 是实测的顶栏高度，
            // 底部是面板预留的那段（和下面 Column 里 Spacer 用的是同一个表达式）。
            val lden0 = LocalDensity.current
            // [r122] 主界面整块包一层：它既是"内容"，也是浮层的背景源。
            // 这一层 Box 不改变任何布局（fillMaxSize + 同样的 constraints），
            // 只是把"主界面"变成一个可以被录制的整体。
            //
            // 这里在组合期直接给 `active` 赋值（普通 var，不进快照）——
            // 放 SideEffect 里会晚一帧，而 Modifier 是在组合里建的：
            // 晚一帧 = 整个浮层生命周期内都不会挂上采样节点。
            val overlayOpen = showMore || showResetConfirm || showSaveRecipe ||
                showRecipeList || showAbout || showExport || showBatch ||
                showExports || showLog || showOsFrame
            navSrc.active = overlayOpen
            Box(Modifier.fillMaxSize().then(
                if (overlayOpen) Modifier.liquidSource(navSrc) else Modifier
            )) {
            // [r171.9.8] 不再传 scale/pan：PhotoBackdrop 的实现早在 r148.2 就
            // 收缩成一层底色，这两个参数标着 UNUSED_PARAMETER 根本不读。但
            // 在组合期读 scaleAnim.value / panAnim.value 会把整个外层 Box 订阅
            // 到动画状态 —— 拖照片时每帧全屏重组一次，正是"触摸发黏"的来源。
            PhotoBackdrop(backdropSrc, roomTint,
                Modifier.fillMaxSize().liquidSource(liquidSrc),
                // 顶栏实测高度（首帧还没量到时按 58dp 兜底，否则照片会先闪一下）
                topInset = with(lden0) { maxOf(topH.toFloat(), 58.dp.toPx()).toDp() },
                // [r124] 传 lambda 而不是先算成 Dp：这个数跟着 layFrac 每帧变，
                // 在组合期算就成了"整屏每帧重组"（见 PhotoBackdrop 的参数注释）。
                bottomInset = { (maxH * layFrac.value - Dv.Space.float).coerceAtLeast(90.dp) })

            Column(Modifier.fillMaxSize()) {
                // [r123] 顶栏**挪出 Column、最后画**（见这个 Column 之后）。
                // 这里只留它的高度：舞台从顶栏下沿开始，和以前一致。
                // TopBar 底 + 8dp；状态栏区域由 Scaffold padding 让开，保持 stage 色
                val topSpacer = with(lden0) { maxOf(topH.toFloat(), 52.dp.toPx()).toDp() } + 8.dp
                Spacer(Modifier.height(topSpacer))
                // ---------- 画面舞台：舞台高度恒定，照片随 sheetFrac 在 graphicsLayer 内等比缩放 ----------
                Box(
                    Modifier.weight(1f).fillMaxWidth()
                        .onSizeChanged { prevW = it.width; prevH = it.height }
                        .onGloballyPositioned { focusBounds.stage = it.boundsInRoot() }
                        .pointerInput(
                            ossState.depthBokeh, ossState.depthTapFocus, showOriginal,
                            engineKind, fotuCfg.selOn,
                        ) {
                            // 对焦/缩放手势挂在无变换的舞台上，坐标按照片真实视觉矩形映射
                            val slopPx = 8.dp.toPx()
                            val fotuPick = engineKind == EngineKind.FOTU && fotuCfg.selOn
                            if (fotuPick) {
                                val r = with(focusBounds) {
                                    if (img.width > 1f && img.height > 1f)
                                        Rect(img.left - stage.left, img.top - stage.top,
                                            img.right - stage.left, img.bottom - stage.top)
                                    else Rect.Zero
                                }
                                detectTapGestures { p ->
                                    if (r.width > 1f && r.height > 1f) {
                                        fotuCfg = fotuCfg.copy(
                                            selU = ((p.x - r.left) / r.width).coerceIn(0f, 1f),
                                            selV = ((p.y - r.top) / r.height).coerceIn(0f, 1f),
                                        )
                                        fotuCommit()
                                    }
                                }
                            } else if (ossState.depthBokeh && ossState.depthTapFocus && !showOriginal) {
                                handleFocusAndZoom(
                                    size = size,
                                    visualRect = {
                                        val s = focusBounds.stage
                                        val i = focusBounds.img
                                        if (i.width > 1f && i.height > 1f)
                                            Rect(i.left - s.left, i.top - s.top,
                                                i.right - s.left, i.bottom - s.top)
                                        else Rect.Zero
                                    },
                                    onFocus = { u, v, commit -> setDepthFocus(u, v, commit) },
                                    prevFocus = { ossState.depthFocusX to ossState.depthFocusY },
                                    scaleAnim = scaleAnim,
                                    panAnim = panAnim,
                                    animScope = animScope,
                                    getPreview = { preview },
                                    stageSize = { prevW to prevH },
                                    onZoomIn = {
                                        if (sheetFrac.value > peekFrac + 0.02f) animTo(peekFrac)
                                    },
                                    slopPx = slopPx,
                                )
                            }
                        }
                        .pointerInput(ossState.depthBokeh, ossState.depthTapFocus) {
                            // 对焦态下多指缩放由舞台对焦手势处理，避免双重缩放
                            if (ossState.depthBokeh && ossState.depthTapFocus) return@pointerInput
                            detectTransformGestures { _, pan, zoom, _ ->
                            val ns = (scaleAnim.value * zoom).coerceIn(1f, 4f)
                            // 一放大就让位到 PEEK
                            if (kotlin.math.abs(zoom - 1f) > 0.02f && ns > 1.06f &&
                                sheetFrac.value > peekFrac + 0.02f
                            ) {
                                animTo(peekFrac)
                            }
                            val panNow = panAnim.value
                            animScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                                scaleAnim.snapTo(ns)
                                if (zoom <= 1.0001f) {
                                    val mul = if (ns > 1f) ns else 1f
                                    val ib = preview; val iw = ib?.width ?: 0; val ih = ib?.height ?: 0
                                    val dw = if (iw > 0 && ih > 0 && prevW > 0) minOf(prevW.toFloat(), prevH.toFloat() * iw / ih) else prevW.toFloat()
                                    val dh = if (iw > 0 && ih > 0 && prevH > 0) minOf(prevH.toFloat(), prevW.toFloat() * ih / iw) else prevH.toFloat()
                                    val pw = dw * ns; val ph = dh * ns
                                    val mx = maxOf(0f, (pw - prevW) / 2f)
                                    val my = maxOf(0f, (ph - prevH) / 2f)
                                    panAnim.snapTo(Offset(
                                        (panNow.x + pan.x * mul).coerceIn(-mx, mx),
                                        (panNow.y + pan.y * mul).coerceIn(-my, my)))
                                }
                            }
                        } }
                        .pointerInput(Unit) { detectTapGestures(
                            onPress = {
                                tryAwaitRelease()
                                showOriginal = false
                            },
                            onLongPress = { showOriginal = true },
                            onDoubleTap = {
                                if (scaleAnim.value > 1.6f) {
                                    animScope.launch {
                                        scaleAnim.animateTo(1f, fluidSpec<Float>(reduceMotion))
                                        panAnim.animateTo(Offset.Zero, fluidSpec<Offset>(reduceMotion))
                                    }
                                } else {
                                    if (sheetFrac.value > peekFrac + 0.02f) animTo(peekFrac)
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
                    val evDelta = exposureEv - renderedEv
                    val evFilter = remember(evDelta) {
                        if (kotlin.math.abs(evDelta) < 0.02f) null
                        else {
                            val g = 2f.pow(evDelta / 2.4f)
                            ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(g, g, g, 1f) })
                        }
                    }
                    val noPhoto = photoBmp == null && engineError == null && renderFail == null &&
                        pendingImport.value == null && pendingShare.value == null
                    when {
                        noPhoto -> Box(
                            Modifier.align(Alignment.TopCenter).fillMaxWidth()
                                // [第2轮裁定 F3] 空态卡顶边 = 胶囊底 + 4dp（舞台顶 + 48dp），
                                // 高度按可见舞台自适应，不被浮起的控制台裁掉
                                .offset(y = 48.dp)
                                .layout { m, c ->
                                    val h = (maxH.toPx() * (1f - layFrac.value) -
                                        topSpacer.toPx() - 48.dp.toPx() - 8.dp.toPx())
                                        .coerceAtLeast(96.dp.toPx()).roundToInt()
                                    val p = m.measure(c.copy(minHeight = h, maxHeight = h))
                                    layout(p.width, h) { p.place(0, 0) }
                                },
                        ) {
                            EmptyStage(
                                onImport = onPickPhoto,
                                onCamera = { showCamera = true },
                            )
                        }
                        bmp != null -> {
                            val develop = remember { androidx.compose.animation.core.Animatable(1f) }
                            LaunchedEffect(previewBase, reduceMotion) {
                                if (previewBase != null && !reduceMotion) {
                                    develop.snapTo(0.82f)
                                    develop.animateTo(1f, tween(Motion.FLOW, easing = Motion.out))
                                } else {
                                    develop.snapTo(1f)
                                }
                            }
                            // 第 2 轮规格 §2.3：Fit 等比，左右 16dp，最大宽 352dp；
                            // 超宽 65:24 由 Fit 自然垂直居中，留白是 stage 纯色 + 静态颗粒。
                            val lden = LocalDensity.current
                            val stageScreenW = with(lden) { prevW.toDp() } + 32.dp
                            val padX = with(lden) { 16.dp.toPx() }
                            val padY = with(lden) { 8.dp.toPx() }
                            val availW = (prevW - padX * 2f).coerceAtLeast(1f)
                            val availH = (prevH - padY * 2f).coerceAtLeast(1f)
                            val maxW = with(lden) { 352.dp.toPx() }
                            val fit = if (prevW > 0 && prevH > 0)
                                minOf(availW / bmp.width.toFloat(), availH / bmp.height.toFloat(), maxW / bmp.width.toFloat())
                            else 1f
                            val dwPx = bmp.width * fit
                            val dhPx = bmp.height * fit
                            val dw = with(lden) { dwPx.toDp() }
                            val dh = with(lden) { dhPx.toDp() }
                            // [第 12 轮] 舞台预览去掉四周模拟片边（夜/日一致），
                            // 照片本身 Fit 居中、左右对称；导出片边仍由片边开关独立控制。
                            val frameT = 0.dp
                            Box(
                                Modifier.size(dw, dh).graphicsLayer {
                                    // [第 11 轮] 无极拖任意停靠位都按「可见舞台」严格居中：
                                    // 舞台顶 = 顶栏下沿 + 8dp，底 = 控制台上沿；不使用 stageRect 的
                                    // 固定胶囊行假设，缩放与平移同用这一对几何边界。
                                    val stageTop = topSpacer + 8.dp
                                    val stageBottom = maxH * (1f - sheetFrac.value)
                                    val stageCenter = (stageTop + stageBottom) / 2f
                                    val targetW = (prevW.toDp() - 32.dp).coerceAtLeast(1.dp)
                                    val targetH = (stageBottom - stageTop - 8.dp).coerceAtLeast(48.dp)
                                    with(lden) {
                                        val tw = targetW.toPx()
                                        val th = targetH.toPx()
                                        val outerWPx = dwPx + frameT.toPx() * 2f
                                        val outerHPx = dhPx + frameT.toPx() * 2f
                                        val stageFit = minOf(tw / outerWPx.coerceAtLeast(1f),
                                            th / outerHPx.coerceAtLeast(1f), 1f).coerceAtLeast(0.1f)
                                        val s = scaleAnim.value * stageFit
                                        scaleX = s; scaleY = s
                                        translationX = panAnim.value.x
                                        val curCenterY = topSpacer.toPx() +
                                            (maxH.toPx() - topSpacer.toPx()) / 2f
                                        translationY = panAnim.value.y +
                                            (stageCenter.toPx() - curCenterY)
                                    }
                                },
                            ) {
                                Box(Modifier.size(dw, dh)) {
                                    Image(bmp.asImageBitmap(), "预览", Modifier.fillMaxSize()
                                        .graphicsLayer { alpha = develop.value }
                                        .onGloballyPositioned { focusBounds.img = it.boundsInRoot() },
                                        contentScale = ContentScale.FillBounds,
                                        colorFilter = if (showOriginal) null else evFilter)
                                    if (depthReticleVisible && ossState.depthBokeh &&
                                        ossState.depthTapFocus && !showOriginal
                                    ) {
                                        DepthFocusReticle(
                                            u = ossState.depthFocusX,
                                            v = ossState.depthFocusY,
                                            invScale = 1f / scaleAnim.value.coerceAtLeast(0.5f),
                                            reduceMotion = reduceMotion,
                                            onGone = { depthReticleVisible = false },
                                            modifier = Modifier.matchParentSize(),
                                        )
                                    }
                                }
                            }
                        }
                        engineError != null -> Text(engineError ?: "", color = Dv.red, fontSize = 11.sp,
                            modifier = Modifier.padding(16.dp))
                        renderFail != null -> Text(renderFail ?: "", color = Dv.red, fontSize = 11.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(24.dp))
                        else -> CircularProgressIndicator(color = Dv.accent, strokeWidth = 2.dp)
                    }
                    if (renderFail != null && bmp != null) {
                        Box(
                            Modifier.align(Alignment.TopCenter).padding(top = 10.dp, start = 12.dp, end = 12.dp)
                                .clip(RoundedCornerShape(Dv.rTile))
                                .background(Color(0xCC2A0F0F))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(renderFail ?: "", color = Dv.red, fontSize = 11.sp, maxLines = 3,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showOriginal && photoBmp != null,
                        modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
                        enter = fadeIn(tween(90)), exit = fadeOut(tween(140)),
                    ) {
                        Row(Modifier.clip(CircleShape)
                            .glass(radius = Dv.rChip, fill = Dv.panelRaised.copy(alpha = 0.94f),
                                rimTop = 0.85f, rimBottom = 0.10f, topHaze = 0.30f)
                            .padding(start = 9.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(5.dp).clip(CircleShape).background(Dv.accent))
                            Spacer(Modifier.width(6.dp))
                            Text("原图 · 松手返回成片", color = Dv.label1, fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium)
                        }
                    }
                    val lastStatus = remember { mutableStateOf<String?>(null) }
                    if (status != null) lastStatus.value = status
                    androidx.compose.animation.AnimatedVisibility(
                        visible = status != null,
                        modifier = Modifier.align(Alignment.BottomCenter)
                            .padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
                        enter = fadeIn(Motion.enter(Motion.QUICK)) +
                            slideInVertically(Motion.settle()) { it / 2 } +
                            scaleIn(Motion.settle(), initialScale = 0.94f),
                        exit = fadeOut(Motion.exit(Motion.QUICK)),
                    ) {
                        lastStatus.value?.let { s ->
                            StatusPill(s, warn = s.contains("失败") || s.contains("卡死") || s.contains("未完成"))
                        }
                    }
                    // [第 10 轮] 对焦胶囊从舞台移到控制台头（46×26dp 中性芯片），
                    // 舞台不再被任何悬浮控件占据，照片居中、上方空白消除。
                }
            }
            // ---------- 顶栏（画在舞台之后，保证玻璃永远在最上面） ----------
            Box(
                Modifier.align(Alignment.TopCenter)
                    .onSizeChanged { topH = it.height },
            ) {
                TopBar(
                    liquid = liquidSrc,
                    onCamera = { showCamera = true },
                    onPickPhoto = onPickPhoto,
                    onGallery = { showGallery = true },
                    onMore = { showMore = true },
                    focusOn = ossState.depthTapFocus,
                    onFocus = {
                        val on = !ossState.depthTapFocus
                        val next = ossState.copy(depthTapFocus = on)
                        onOssChange(next)
                        OssPrefs.save(ctx, next)
                    },
                )
            }

            // ---------- 暗房控制台（第 2 轮：实底面板 + 固定三档） ----------
            // [第 9 轮 P0-2] 内容下拉不再带动控制台换档：此前 sheetNested 在内容滚到顶后
            // 把剩余下拉量转给 dragSheet，采集时一次「回到内容顶」的滑动就会把默认档
            // （HALF 0.46 → yT=1806）拖到 PEEK 与 HALF 之间（yT≈2456），把滑条与铭牌
            // 裁在底缘圆角里。停靠档现在只由片名/把手区的显式竖直拖动改变，正文滚动
            // 永远不改变控制台高度。
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(start = Dv.Space.float, end = Dv.Space.float, bottom = Dv.Space.float)
                    // 高度在 measure 期读 sheetFrac，拖动零重组
                    .layout { measurable, c ->
                        val gap = Dv.Space.float.toPx()
                        val h = (maxH.toPx() * sheetFrac.value - gap)
                            .coerceAtLeast(90.dp.toPx()).roundToInt()
                        val placeable = measurable.measure(c.copy(minHeight = h, maxHeight = h))
                        layout(placeable.width, h) { placeable.place(0, 0) }
                    }
                    .clipToBounds()
            ) {
                SkinConsoleSurface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxWidth()) {
                // 控制台头：高 64dp（56dp 装不下 26sp 片名 + 12.5sp 后缀 + 11sp 副行）
                // 左：片名 serif 26sp Normal + 12.5sp serif 后缀 + 副行 11sp label3/tnum
                // 右：撤销 / 重做（36dp 热区）+ 导出圆键 44dp amberKey 三态
                val fullName = labelOf(filmVariant)
                val nameDot = fullName.indexOf(" · ")
                val mainName = if (nameDot > 0) fullName.substring(0, nameDot) else fullName
                val subName = if (nameDot > 0) fullName.substring(nameDot + 3) else ""
                val showSub = subName.isNotEmpty() && !collapsed && !busy
                val canUndoNow = if (engineKind == EngineKind.FOTU) fotuUndoStack.size >= 2 else canUndo
                val canRedoNow = if (engineKind == EngineKind.FOTU) fotuRedoStack.isNotEmpty() else canRedo
                // [第 6 轮 P0-1] 片名宽度受滚花鼓轴左缘约束：console_top 1440px 中鼓轴始于 x≈492px
                // （≈0.3417×屏宽），扣左 16dp 与 8dp 呼吸；单行自动缩字号，保证任意片名不越过鼓轴。
                val titleMaxW = (LocalConfiguration.current.screenWidthDp.dp * 0.335f - 24.dp)
                    .coerceAtLeast(80.dp)
                // [第 6 轮 P0-1] 片名宽度受滚花鼓轴左缘约束：console_top 1440px 中鼓轴始于
                // x≈492px，扣左 16dp 与 8dp 呼吸。0.72 系数补偿衬线字形相对默认度量的额外字宽，
                // 保证 Royal Gold 200 / Kodak Elite Chrome Extra Color 100 等长名单行不越界、不省略。
                val titleDensity = LocalDensity.current
                val titleMeasurer = rememberTextMeasurer()
                val titleMaxPx = with(titleDensity) { titleMaxW.toPx() }
                val titleNaturalW = titleMeasurer.measure(
                    AnnotatedString(mainName),
                    style = TextStyle(fontFamily = Dv.serif, fontWeight = FontWeight.Normal,
                        letterSpacing = 0.1.sp, fontSize = Dv.Type.page.sp),
                    maxLines = 1,
                ).size.width
                val titleFontSize = (Dv.Type.page *
                    (titleMaxPx * 0.72f / titleNaturalW.coerceAtLeast(1).toFloat()))
                    .coerceIn(11f, Dv.Type.page).sp
                // [第 10 轮] 以「胶片 / 调色 / 冲洗 / 出片」为界，页签以上除导出键外
                // 整条控制台头（片名 + 空白 + 对焦 + 撤销 / 重做）都可按住上下拖动换档。
                val dragHeader = Modifier.pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            sheetHint = false; sheetVt.resetTracking()
                        },
                        onDragEnd = { settleSheet(sheetVt.calculateVelocity().y) },
                        onDragCancel = { settleSheet(0f) },
                    ) { change, dy ->
                        change.consume()
                        sheetVt.addPosition(change.uptimeMillis, change.position)
                        dragSheet(dy)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(74.dp)
                        .padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.weight(1f).height(64.dp).then(dragHeader),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                    Column(
                        Modifier.width(titleMaxW)
                            // 点击片名（未被拖动消费）→ 切到「胶片」页并定位当前卡
                            .clickable(remember { MutableInteractionSource() }, indication = null) {
                                tab = 0
                                if (section != 0) { section = 0; thumbReq++ }
                                Haptics.tick(ctx)
                            }
                    ) {
                        Text(
                            mainName,
                            color = Dv.label1,
                            fontSize = titleFontSize, fontFamily = Dv.serif,
                            fontWeight = FontWeight.Normal,
                            letterSpacing = 0.1.sp, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                        if (showSub) {
                            Text(
                                subName,
                                color = Dv.label2,
                                fontSize = 12.5.sp, fontFamily = Dv.serif,
                                fontWeight = FontWeight.Normal,
                                letterSpacing = 0.2.sp, maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(if (showSub) 2.dp else 4.dp))
                        if (busy) {
                            Text(
                                "冲洗中 · ${progress.firstOrNull { it.active }?.label ?: "准备"}",
                                color = Dv.orangeLight, fontSize = 11.sp, maxLines = 1,
                            )
                        } else {
                            // [第 7 轮 §1] 副行三段（片幅 / 相纸 / EV）必须全部落在鼓轴左侧的
                            // titleMaxW 内；按真实排版逐档缩字号，不省略、不换行、不撞鼓轴。
                            val stripItems = listOf(
                                "片幅" to FORMATS.getOrElse(formatIdx) { "" }.substringBefore(' '),
                                (if (effectiveScan) "直扫" else "相纸") to
                                    (if (effectiveScan) "底片" else shortLabelOf(printVariant)),
                                "EV" to "%+.2f".format(exposureEv),
                            )
                            androidx.compose.ui.layout.SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
                                val maxW = titleMaxPx.toInt()
                                fun stripAt(sp: Float) = subcompose("strip_$sp") {
                                    ParamStrip(stripItems, fontSp = sp, separatorGap = 3.dp)
                                }.first().measure(androidx.compose.ui.unit.Constraints())
                                var sp = 10.5f
                                var pl = stripAt(sp)
                                while (pl.width > maxW && sp > 8.0f) {
                                    sp -= 0.25f
                                    pl = stripAt(sp)
                                }
                                layout(maxW, pl.height) { pl.place(0, 0) }
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Spacer(Modifier.width(6.dp))
                    // [第 11 轮] 对焦入口已移至顶栏相机按钮左侧，控制台头只留撤销/重做
                    // 撤销 / 重做：36dp 热区，label2 刻印图标
                    Box(
                        Modifier.size(36.dp)
                            .semantics { contentDescription = "撤销" }
                            .iosTap(enabled = canUndoNow, pressDim = 0.55f, haptic = true) {
                                if (engineKind == EngineKind.FOTU) fotuUndoOnce() else undoOnce()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        GlyphIcon(Glyph.Undo,
                            if (canUndoNow) Dv.label2 else Dv.label3.copy(alpha = 0.62f), 17.dp)
                    }
                    Box(
                        Modifier.size(36.dp)
                            .semantics { contentDescription = "重做" }
                            .iosTap(enabled = canRedoNow, pressDim = 0.55f, haptic = true) {
                                if (engineKind == EngineKind.FOTU) fotuRedoOnce() else redoOnce()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.graphicsLayer { scaleX = -1f }) {
                            GlyphIcon(Glyph.Undo,
                                if (canRedoNow) Dv.label2 else Dv.label3.copy(alpha = 0.62f), 17.dp)
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    } // Row(dragHeader)：导出键留在外层，不参与拖动
                    // [增量素材 §3.2] 顶栏右上：v5 齐平烧釉 44dp + 下方蚀刻「导出」；
                    // 整组 52×76dp 中心 = 旧 52dp 按钮中心，右缘仍贴右 16dp
                    var exportPressed by remember { mutableStateOf(false) }
                    DvExportKey(
                        enabled = session != 0L,
                        pressed = exportPressed,
                        onPressedChange = { exportPressed = it },
                        onClick = {
                            if (session != 0L) {
                                if (engineKind == EngineKind.FOTU) showFotuExport = true
                                else showExport = true
                            }
                        },
                    )
                }

                // [第 13 轮] 页签文字恢复 r171.9.107 原名：胶片 / 相纸 / 影调 / 调校；
                // 现有 A 方案 UI 元素与素材全部保留，仅改文字与分类映射。
                val recipeTabs = listOf("胶片", "相纸", "影调", "调校")
                Row(
                    Modifier.fillMaxWidth()
                        .padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 0.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    UnderlineTabs(
                        labels = recipeTabs,
                        index = tab.coerceIn(0, 3),
                        onSelect = { t ->
                            tab = t
                            // 0=胶片 / 1=相纸 共用 FilmShelf 的 section
                            if (t <= 1 && section != t) { section = t; thumbReq++ }
                            Haptics.tick(ctx)
                        },
                        reduceMotion = reduceMotion,
                        amberPointer = true,
                    )
                }

                // 内容区：第 3 轮四页签真内容；支持左右滑切换页签
                val thumbMerged = remember(thumbBase, thumbCache) {
                    if (thumbCache.isEmpty()) thumbBase else thumbBase + thumbCache
                }
                val fotuPanel: @Composable (Int) -> Unit = { g ->
                    FotufilmPanel(
                        cfg = fotuCfg, onCfg = { fotuCfg = it },
                        available = fotuReady,
                        unavailableReason = fotuUnavailableReason,
                        reduceMotion = reduceMotion,
                        onUndo = { fotuUndoOnce() },
                        onRedo = { fotuRedoOnce() },
                        canUndo = fotuUndoStack.size >= 2,
                        canRedo = fotuRedoStack.isNotEmpty(),
                        onCommit = { fotuCommit() },
                        modifier = Modifier.fillMaxWidth(),
                        scrollState = fotuScroll,
                        onAutoAdjust = { fotuAutoAdjust() },
                        autoAdjustBusy = fotuAutoBusy,
                        autoAdjustNote = fotuAutoNote,
                        ossState = ossState,
                        onOssState = ::onOssChange,
                        onApplyOssPaper = ::applyOssPaper,
                        libraryRev = ossLibRev,
                        onLibraryChange = ::onOssLibraryChange,
                        jumpToLens = fotuJumpLens,
                        onShuffleLeak = ::shuffleLeak,
                        onRestoreCameraLeak = ::restoreCameraLeak,
                        canRestoreCameraLeak = leakBackup != null,
                        onShuffleEdge = ::shuffleEdge,
                        onDepthBokehRefresh = ::onDepthBokehRefresh,
                        lockedGroup = g,
                    )
                }
                // 冲洗页主角：两张引擎铭牌（透明细框，与 skin_panel_body 连续）
                val engineCards: @Composable () -> Unit = {
                    Box(Modifier.fillMaxWidth().fillMaxHeight().clipToBounds()) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        val options = listOf(
                            EngineKind.DEYVA to "胶片 · 相纸 · 影调 · 调校；含片边、日期后背、暗房与 HDR/DNG 导出",
                            EngineKind.FOTU to "胶片档案 · 输出介质 · 场景光源；颗粒与光晕随档案烘焙",
                        )
                        options.forEachIndexed { idx, (kind, desc) ->
                            EngineNameplate(
                                index = idx, kind = kind, desc = desc,
                                selected = kind == engineKind,
                                fotuReady = fotuReady,
                                fotuUnavailableReason = fotuUnavailableReason,
                            ) {
                                if (kind != engineKind) {
                                    EngineChoice.set(ctx, kind)
                                    status = "已切换到${kind.label}"
                                    if (kind == EngineKind.FOTU && !fotuReady) {
                                        status = "已切换到${kind.label}：" +
                                            (fotuUnavailableReason ?: "缺少引擎库或胶片档案")
                                    }
                                }
                            }
                        }
                        Text(
                            "两个引擎的参数互不相通：各自记住自己的调整，存配方也分开列。",
                            color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                            modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp),
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(
                                horizontal = Dv.Space.gutter, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("记住上次引擎 · " + (if (rememberEngine) "开" else "关"),
                                    color = Dv.label1, fontSize = Dv.Type.body.sp)
                                Text("关后每次启动回到 Deyva 引擎", color = Dv.label3, fontSize = 10.5.sp)
                            }
                            DvToggle(rememberEngine, {
                                rememberEngine = it
                                EngineKind.setRemember(ctx, rememberEngine)
                                status = if (rememberEngine) "已开启记忆：启动恢复上次引擎"
                                         else "已关闭记忆：启动回到 Deyva 引擎"
                            }, desc = "记住上次引擎")
                        }
                    }
                    }
                }
                val filmPage: @Composable () -> Unit = {
                        // ---- 0 · 胶片页：FilmShelf 外壳（四套底盒 + 叠印，无曝光滑杆）----
                        FilmShelf(
                            thumbCache = thumbMerged,
                            section = section, onSection = { s -> section = s; tab = s; thumbReq++ },
                            filmVariant = filmVariant, onFilmVariant = {
                                filmVariant = it
                                val want = paperForFilm(it, printVariant)
                                if (want != printVariant) printVariant = want
                                renderTick++
                            },
                            printVariant = printVariant, bwGrade = bwGrade,
                            onBwGrade = { bwGrade = it; renderTick++ },
                            onPrintVariant = {
                                printVariant = it
                                scanFilm = false
                                diActive = false
                                renderTick++
                            },
                            scanFilm = effectiveScan,
                            onScanFilm = { scanFilm = it; if (it) diActive = false; renderTick++ },
                            diActive = diActive,
                            onDi = { diActive = it; if (it) scanFilm = false; renderTick++ },
                            autoScanPositive = autoScanPositive,
                            onAutoScanPositive = { autoScanPositive = it; renderTick++ },
                            isPositiveFilm = isPositiveFilm(filmVariant),
                            filmTrueColor = filmTrueColor,
                            onFilmTrueColor = { filmTrueColor = it },
                            onVisible = { ids ->
                                if (ids != visibleStock) { visibleStock = ids; thumbReq++ }
                            },
                            reduceMotion = reduceMotion,
                            usePackageArt = photoBmp == null,
                        )
                }
                val tonePage: @Composable () -> Unit = {
                        // ---- 1 · 调色页：曝光主角 + 副控（宽容度 / 白平衡 / 曲线 / HDR）+ 全部参数壳 ----
                        Column(
                            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        ) {
                            val toneCommit: () -> Unit = {
                                toneSettleReq = true
                                toneSettle++
                                if (!tone.isIdentity) {
                                    Diagnostics.log("tone", "Layer2 ${previewBase?.width}x${previewBase?.height} " +
                                        "色温=${"%.0f".format(tone.temp)} 色调=${"%.0f".format(tone.tint)} " +
                                        "曝光=${"%.2f".format(tone.exposure)} 对比=${"%.0f".format(tone.contrast)} " +
                                        "饱和=${"%.0f".format(tone.saturation)} 暗角=${"%.0f".format(tone.vignette)} " +
                                        "耗时=${toneMs.get()}ms${if (toneFast) "(拖动期降半分辨率)" else ""}")
                                }
                            }
                            DvIndexHead("00", "曲线", "RGB / R / G / B")
                            // 曲线：CurveEditor + RGB/R/G/B + 复位
                            var chan by remember { mutableIntStateOf(0) }
                            val points = when (chan) {
                                1 -> tone.curveR; 2 -> tone.curveG; 3 -> tone.curveB
                                else -> tone.curveRgb
                            }
                            val setPoints: (List<Float>) -> Unit = { np ->
                                tone = when (chan) {
                                    1 -> tone.copy(curveR = np)
                                    2 -> tone.copy(curveG = np)
                                    3 -> tone.copy(curveB = np)
                                    else -> tone.copy(curveRgb = np)
                                }
                            }
                            val chanTint = when (chan) {
                                1 -> Color(0xFFFF7A6E); 2 -> Color(0xFF7ED08A)
                                3 -> Color(0xFF7EA8FF); else -> Dv.accent
                            }
                            Row(
                                Modifier.fillMaxWidth().padding(
                                    start = Dv.Space.gutter, end = Dv.Space.gutter,
                                    top = 4.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Label("曲线", color = Dv.label1, size = 13f)
                                Spacer(Modifier.weight(1f))
                                DvChipGroup(listOf("RGB", "R", "G", "B"), chan,
                                    { chan = it }, modifier = Modifier.width(168.dp))
                                val dirty = !Layer2.isLinear(points)
                                Box(
                                    Modifier.clip(RoundedCornerShape(6.dp))
                                        .iosTap(enabled = dirty, pressDim = 0.7f, haptic = true) {
                                            setPoints(Layer2.LINEAR)
                                            toneCommit()
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                ) {
                                    Text("复位", color = if (dirty) Dv.label2 else Dv.label4,
                                        fontSize = 11.sp)
                                }
                            }
                            CurveEditor(
                                points = points, hist = toneHist, chan = chan, cfg = tone,
                                tint = chanTint, height = 150.dp,
                                onChange = setPoints, onCommit = toneCommit,
                            )
                            Text(curveHint(points), color = Dv.label3, fontSize = 11.sp, maxLines = 1,
                                modifier = Modifier.fillMaxWidth().padding(
                                    start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 2.dp))
                            // 主角：曝光 TickerSlider —— 轨 3dp、刻度 6/3、旋钮 22dp（knob_knurl_22）、
                            // 拖动 scale 1.30 settle、大读数 40sp tnum、ResetDot（↺）在读数旁
                            Column(Modifier.fillMaxWidth()) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("01", color = Dv.label3, fontSize = 10.sp,
                                        fontFamily = Dv.mono, textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                        modifier = Modifier.width(24.dp))
                                    Spacer(Modifier.width(8.dp))
                                    // [第 37 轮] 这一组是曝光主角（−3…+3 EV），与 04「影调」重名会造成分类混乱。
                                    Text("曝光", color = Dv.label1, fontSize = 18.sp,
                                        fontFamily = Dv.nameSerif, fontWeight = FontWeight.Normal)
                                    Spacer(Modifier.weight(1f))
                                    Mono("−3 EV … +3 EV", color = Dv.label2, size = 11f)
                                }
                                Box(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter)
                                    .height(1.dp).background(Dv.track.copy(alpha = 0.55f)))
                            }
                            Column(
                                Modifier.fillMaxWidth().padding(
                                    start = Dv.Space.gutter, end = Dv.Space.gutter,
                                    top = 6.dp, bottom = 6.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("曝光", color = Dv.label1, fontSize = 14.sp)
                                    if (abs(exposureEv) > 0.01f) {
                                        Spacer(Modifier.width(4.dp))
                                        Box(Modifier.size(4.dp).clip(CircleShape)
                                            .background(Dv.accentText))
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Row(verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.pointerInput(Unit) {
                                            detectTapGestures(onDoubleTap = {
                                                exposureEv = 0f; renderTick++
                                            })
                                        }) {
                                        DotReadout("%+.2f".format(exposureEv))
                                        Spacer(Modifier.width(4.dp))
                                        ResetDot(enabled = abs(exposureEv) > 0.01f,
                                            reduceMotion = reduceMotion) {
                                            exposureEv = 0f; renderTick++
                                        }
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                TickerSlider(
                                    value = exposureEv, onValueChange = { exposureEv = it },
                                    onValueChangeFinished = { renderTick++ },
                                    valueRange = -3f..3f, snapStep = 0.25f, majorStep = 1f,
                                    reduceMotion = reduceMotion, default = 0f,
                                    showReset = false,
                                    endLabels = "−3 EV" to "+3 EV",
                                )
                            }
                            Hairline(alpha = 0.06f)
                            DvIndexHead("02", "宽容度与白平衡", "扫描后白平衡")
                            // 副控顶部：宽容度开关（原逻辑一字未改）
                            val lj = latitudeJson
                            val stops = lj?.let { latNum(it, "latitude_stops") }
                            val hiPull = lj?.let { latNum(it, "highlight_pull_back") }
                            val shPull = lj?.let { latNum(it, "shadow_pull_back") }
                            Row(
                                Modifier.fillMaxWidth().padding(
                                    horizontal = Dv.Space.gutter, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("宽容度", color = Dv.label1, fontSize = Dv.Type.body.sp,
                                    modifier = Modifier.weight(1f))
                                if (stops != null) Text(
                                    "%.1f 档".format(stops), color = Dv.label2,
                                    fontSize = Dv.Type.body.sp)
                                Spacer(Modifier.width(8.dp))
                                DvToggle(latitudeOn, {
                                    latitudeOn = it
                                    if (!it) latitudeDeltaRef.set(null)
                                    renderTick++
                                }, desc = "场景宽容度")
                            }
                            if (latitudeOn && stops == null) {
                                Text("测量中…（下一次渲染完成后出结果）", color = Dv.label3,
                                    fontSize = 10.5.sp,
                                    modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp))
                            } else if (stops != null) {
                                Text(
                                    "高光 ${if (hiPull != null) "%+.2f".format(hiPull) else "—"} · " +
                                    "阴影 ${if (shPull != null) "%+.2f".format(shPull) else "—"} EV",
                                    color = Dv.label2, fontSize = 10.5.sp,
                                    modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp),
                                )
                                Text(
                                    "按建议调整冲洗", color = Dv.accent, fontSize = 10.5.sp,
                                    modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp)
                                        .iosTap { applyLatitudeSuggestion(lj!!) },
                                )
                            }
                            Hairline(alpha = 0.07f)
                            Label("白平衡", color = Dv.label3, size = 11f,
                                modifier = Modifier.padding(start = Dv.Space.gutter, top = 6.dp, bottom = 2.dp))
                            ToneParamBlock("色温", "%+.0f".format(tone.temp), note = "扫描后白平衡") {
                                TickerSlider(value = tone.temp,
                                    onValueChange = { tone = tone.copy(temp = it) },
                                    onValueChangeFinished = toneCommit,
                                    valueRange = -100f..100f, snapStep = 1f, majorStep = 25f,
                                    reduceMotion = reduceMotion, default = 0f,
                                    endLabels = "冷" to "暖")
                            }
                            ToneParamBlock("色调", "%+.0f".format(tone.tint), note = "绿 / 品红偏移") {
                                TickerSlider(value = tone.tint,
                                    onValueChange = { tone = tone.copy(tint = it) },
                                    onValueChangeFinished = toneCommit,
                                    valueRange = -100f..100f, snapStep = 1f, majorStep = 25f,
                                    reduceMotion = reduceMotion, default = 0f,
                                    endLabels = "绿" to "品红")
                            }
                            DvIndexHead("03", "HDR 模拟", "高动态范围")
                            // HDR 模拟 / HDR 开关（原逻辑一字未改）
                            Row(
                                Modifier.fillMaxWidth().padding(
                                    horizontal = Dv.Space.gutter, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("HDR 模拟", color = Dv.label1, fontSize = 14.sp)
                                Spacer(Modifier.weight(1f))
                                DvActionKey("HDR", onClick = {
                                    if (session != 0L) previewHdr = !previewHdr
                                }, enabled = session != 0L, desc = "HDR 模拟",
                                    dot = true, dotActive = previewHdr)
                            }
                            Hairline(alpha = 0.06f)
                            // [第 11 轮] 「全部参数」6 组直接释放到调色主页，按 04–09 接续排序；
                            // 仅重排位置，控件与 UI 素材沿用现有渲染结果。
                            ToneTab(
                                cfg = tone, hist = toneHist,
                                onChange = { tone = it },
                                onCommit = { toneSettleReq = true; toneSettle++ },
                                reduceMotion = reduceMotion,
                                ossState = ossState, onOssState = ::onOssChange,
                                fotuCfg = fotuCfg, onFotuCfg = { fotuCfg = it },
                                onApplyOssPaper = ::applyOssPaper,
                                status = { status = it },
                                libraryRev = ossLibRev, onLibraryChange = ::onOssLibraryChange,
                                onDepthBokehRefresh = ::onDepthBokehRefresh,
                                allParamsOnly = true, displayIndexOffset = 3,
                            )
                        }
                }
                val formatTabBody: @Composable (Boolean) -> Unit = { adv ->
                        // ---- 3 · 出片页：画幅 + 裁剪比例 + 几何折叠 + 高级调校入口（adv=true 直接进 8 组真实控件）----
                        FormatTab(
                            outputAdvanced = adv,
                            onOpenAdvanced = { advancedOpen = true },
                            // [第 9 轮 P0-5] 高级调校二级页默认 8 组全展开（真实滑条/枚举/开关
                            // 立即在场）；出片主页仍沿用用户自己的 formatOpen 折叠习惯。
                            openSections = if (adv) setOf(1, 6, 3, 2, 4, 5, 7, 8) else formatOpen,
                            onToggleSection = { i ->
                                formatOpen = if (i in formatOpen) formatOpen - i else formatOpen + i
                            },
                            debrisOpen = debrisOpen, onDebrisOpen = { debrisOpen = it },
                            scrollState = formatScroll,
                            formatIdx = formatIdx, onFormat = { formatIdx = it; renderTick++ },
                            antihalationRemoved = antihalationRemoved,
                            onAntihalation = { antihalationRemoved = it; renderTick++ },
                            halation = halationAmount, onHalationChange = { halationAmount = it },
                            onHalationCommit = { renderTick++ },
                            grain = grainAmount, onGrainChange = { grainAmount = it },
                            onGrainCommit = { renderTick++ },
                            grainSize = grainSize, onGrainSizeChange = { grainSize = it },
                            onGrainSizeCommit = { renderTick++ },
                            grainSoft = grainSoft, onGrainSoftChange = { grainSoft = it },
                            onGrainSoftCommit = { renderTick++ },
                            grainOwn = StockGrain.own(filmVariant),
                            densityGamma = densityGamma, onDensityGamma = { densityGamma = it },
                            onDensityGammaCommit = { renderTick++ },
                            sceneCurve = sceneCurve, onSceneCurve = { sceneCurve = it },
                            sceneApplied = sceneApplied == sceneCurve,
                            sceneSupported = !photoIsRaw,
                            onSceneCommit = { sceneTick++ },
                            onApplySceneCurve = { sceneTick++ },
                            pairActive = pairActive, compositeBusy = compositeBusy,
                            onDoubleExposure = {
                                compMode = 0
                                compPicker.launch(PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            onHalfFramePair = {
                                compMode = 1
                                compPicker.launch(PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            onPairOff = { pairActive = false; renderTick++ },
                            canUndoComposite = compositeFrom != null,
                            onUndoComposite = {
                                compositeFrom?.let { u ->
                                    pairActive = false; compositeFrom = null
                                    if (srcUri == u) status = "当前已是叠片前的原片" else {
                                        keepSettingsOnImport = true
                                        pendingImport.value = u
                                    }
                                }
                            },
                            overscanActive = overscanActive, onOverscanActive = { on ->
                                if (on) {
                                    overscanFormat = osBestFormat(sourceW, sourceH)
                                    forceNoOverscan = false
                                    osCropCx = 0.5f; osCropCy = 0.5f; osZoom = 1f
                                }
                                if (!on) pairActive = false
                                overscanActive = on; renderTick++
                            },
                            overscanFormat = overscanFormat, onOverscanFormat = {
                                forceNoEdgeText = false
                                pairActive = false
                                overscanFormat = it
                                osCropCx = 0.5f; osCropCy = 0.5f; osZoom = 1f
                                renderTick++
                            },
                            onOpenFrame = { showOsFrame = true },
                            overscanFog = overscanFog,
                            onOverscanFog = { overscanFog = it }, onOverscanFogCommit = { renderTick++ },
                            overscanLeaks = overscanLeaks,
                            onOverscanLeaks = { overscanLeaks = it },
                            onOverscanLeaksCommit = { renderTick++ },
                            osPerfGlow = osPerfGlow,
                            onOsPerfGlow = { osPerfGlow = it }, onOsPerfGlowCommit = { renderTick++ },
                            osPerfSpread = osPerfSpread,
                            onOsPerfSpread = { osPerfSpread = it },
                            onOsPerfSpreadCommit = { renderTick++ },
                            osHalo = osHalo, onOsHalo = { osHalo = it },
                            onOsHaloCommit = { renderTick++ },
                            osDebris = osDebris, onOsDebris = { osDebris = it },
                            onOsDebrisCommit = { renderTick++ },
                            osDebrisSize = osDebrisSize, onOsDebrisSize = { osDebrisSize = it },
                            onOsDebrisSizeCommit = { renderTick++ },
                            osDebrisStrength = osDebrisStrength,
                            onOsDebrisStrength = { osDebrisStrength = it },
                            onOsDebrisStrengthCommit = { renderTick++ },
                            osDebrisFiber = osDebrisFiber,
                            onOsDebrisFiber = { osDebrisFiber = it },
                            onOsDebrisFiberCommit = { renderTick++ },
                            osDebrisScratch = osDebrisScratch,
                            onOsDebrisScratch = { osDebrisScratch = it },
                            onOsDebrisScratchCommit = { renderTick++ },
                            overscanLeakKind = overscanLeakKind,
                            onOverscanLeakKind = { overscanLeakKind = it; renderTick++ },
                            overscanGate = overscanGate,
                            onOverscanGate = { overscanGate = it; renderTick++ },
                            overscanHoles = overscanHoles,
                            onOverscanHoles = { overscanHoles = it; renderTick++ },
                            overscanCarrier = overscanCarrier,
                            onOverscanCarrier = { overscanCarrier = it; renderTick++ },
                            overscanEdgeText = overscanEdgeText,
                            onOverscanEdgeText = {
                                if (it) forceNoEdgeText = false
                                overscanEdgeText = it; renderTick++
                            },
                            onReseed = ::shuffleEdge,
                            onShuffleLeak = ::shuffleLeak,
                            onRestoreCameraLeak = ::restoreCameraLeak,
                            canRestoreCameraLeak = leakBackup != null,
                            dateBack = dateBack, onDateBack = { dateBack = it },
                            onDateBackCommit = { renderTick++ },
                            edgeExtra = EdgeExtraCfg(
                                fNumber = overscanFNumber, frameNumber = overscanFrameNumber,
                                insetX = dateInsetX, insetY = dateInsetY,
                            ),
                            onEdgeExtra = { e ->
                                overscanFNumber = e.fNumber; overscanFrameNumber = e.frameNumber
                                dateInsetX = e.insetX; dateInsetY = e.insetY
                            },
                            onEdgeExtraCommit = { renderTick++ },
                            cropRatioIdx = cropRatioIdx,
                            onCropRatio = { cropRatioIdx = it; cameraCrop = null; renderTick++ },
                            rotationDeg = rotationDeg,
                            onRotation = { rotationDeg = it; cameraCrop = null },
                            onRotationCommit = { cameraCrop = null; renderTick++ },
                            quarterTurns = quarterTurns,
                            onQuarterTurns = { quarterTurns = it; cameraCrop = null; renderTick++ },
                            flipH = flipH, onFlipH = { flipH = it; cameraCrop = null; renderTick++ },
                            flipV = flipV, onFlipV = { flipV = it; cameraCrop = null; renderTick++ },
                            darkroom = DarkroomCfg(
                                exposure = printExposure, yShift = yFilterShift, mShift = mFilterShift,
                                preflash = preflashExposure, glare = glareAmount,
                                dirCouplers = dirCouplersAmount, halationScatter = halationScatter,
                                cmActive = cmActive, cmHighlights = cmHighlights,
                                cmShadows = cmShadows, cmCore = cmCore, cmScale = cmScale,
                            ),
                            onDarkroom = { d ->
                                printExposure = d.exposure; yFilterShift = d.yShift; mFilterShift = d.mShift
                                preflashExposure = d.preflash; glareAmount = d.glare
                                dirCouplersAmount = d.dirCouplers; halationScatter = d.halationScatter
                                cmActive = d.cmActive; cmHighlights = d.cmHighlights
                                cmShadows = d.cmShadows; cmCore = d.cmCore; cmScale = d.cmScale
                            },
                            onDarkroomCommit = { renderTick++ },
                            camera = CameraCfg(
                                filter = cameraFilter, aeMethod = autoExposureMethod, lensBlur = lensBlurUm,
                            ),
                            onCamera = { c ->
                                cameraFilter = c.filter; autoExposureMethod = c.aeMethod; lensBlurUm = c.lensBlur
                            },
                            onCameraCommit = { renderTick++ },
                            diffusion = DiffusionCfg(
                                active = diffusionActive, family = diffusionFamily,
                                strength = diffusionStrength, warmth = diffusionWarmth,
                                scale = diffusionScale,
                                coreIntensity = diffusionCoreInt, coreSize = diffusionCoreSize,
                                haloIntensity = diffusionHaloInt, haloSize = diffusionHaloSize,
                                bloomIntensity = diffusionBloomInt, bloomSize = diffusionBloomSize,
                            ),
                            onDiffusion = { d ->
                                diffusionActive = d.active; diffusionFamily = d.family
                                diffusionStrength = d.strength; diffusionWarmth = d.warmth
                                diffusionScale = d.scale
                                diffusionCoreInt = d.coreIntensity; diffusionCoreSize = d.coreSize
                                diffusionHaloInt = d.haloIntensity; diffusionHaloSize = d.haloSize
                                diffusionBloomInt = d.bloomIntensity; diffusionBloomSize = d.bloomSize
                            },
                            onDiffusionCommit = { renderTick++ },
                            star = StarFilterCfg(
                                active = starActive, strength = starStrength, length = starLength,
                            ),
                            onStar = { s ->
                                starActive = s.active; starStrength = s.strength; starLength = s.length
                            },
                            onStarCommit = { renderTick++ },
                            filmTrueColor = filmTrueColor, onFilmTrueColor = { filmTrueColor = it },
                            trueColorCastM = if (filmTrueColor) (filmCastCc(filmVariant)?.get(0) ?: 0f) else 0f,
                            trueColorCastY = if (filmTrueColor) (filmCastCc(filmVariant)?.get(1) ?: 0f) else 0f,
                            hasShootingData = photoDataLine.isNotBlank(),
                            canvasGamut = canvasGamut, onCanvasGamut = { canvasGamut = it; renderTick++ },
                            cameraCropActive = cameraCrop != null,
                            reduceMotion = reduceMotion,
                            outputOnly = true,
                            onOpenExports = { showExports = true },
                            onOpenBatch = { showBatch = true },
                            onOpenExportFormat = {
                                if (engineKind == EngineKind.FOTU) showFotuExport = true
                                else showExport = true
                            },
                        )
                }
                val outputPage: @Composable () -> Unit = { formatTabBody(false) }
                Box(
                    Modifier.weight(1f).fillMaxWidth().clipToBounds()
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onHorizontalDrag = { _, dragAmount ->
                                    if (abs(dragAmount) > 18f) {
                                        val next = (tab + if (dragAmount < 0f) 1 else -1).coerceIn(0, 3)
                                        if (next != tab) {
                                            tab = next
                                            if (next <= 1 && section != next) { section = next; thumbReq++ }
                                            Haptics.tick(ctx)
                                        }
                                    }
                                },
                            )
                        }
                ) {
                    // [第11轮] 调色 6 组已在主页展开；仅保留出片「高级调校」二级页
                    if (advancedOpen && engineKind == EngineKind.DEYVA) {
                        Column(Modifier.fillMaxWidth().fillMaxHeight()) {
                            DvSubHeader("高级调校", "8 组", onBack = { advancedOpen = false })
                            formatTabBody(true)
                        }
                    } else if (engineKind == EngineKind.FOTU) {
                        // [第8轮] FotoFilm 引擎下：冲洗组直接占满内容区，引擎铭牌由「更多 → 冲洗引擎」承载；
                        // 出片组的二级入口与面板纵向分区，不再叠压。
                        if (tab == 3) {
                            Column(Modifier.fillMaxWidth().fillMaxHeight()) {
                                Row(
                                    Modifier.fillMaxWidth().padding(
                                        start = Dv.Space.gutter, end = Dv.Space.gutter,
                                        top = 4.dp, bottom = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    DvChip("已导出胶片", false, { showExports = true }, size = 11, action = true)
                                    DvChip("批量冲洗", false, { showBatch = true }, size = 11, action = true)
                                }
                                Box(Modifier.weight(1f).fillMaxWidth()) { fotuPanel(tab) }
                            }
                        } else {
                            fotuPanel(tab)
                        }
                    } else {
                        // [第 13 轮] 恢复旧版四分类语义：胶片 / 相纸 / 影调 / 调校；
                        // 引擎切换仍在「更多 → 冲洗引擎」，不占主页分类。
                        when (tab) {
                            0, 1 -> filmPage()
                            2 -> tonePage()
                            3 -> outputPage()
                        }
                    }
                }
                }   // ← 关闭控制台内容 Column
                }   // ← 关闭 SkinConsoleSurface（底纹 + 顶壳）
            }
            // [导出进度条辉光 v2] 编辑照片时的即内渲染进度：辉光管中心骑在控制台顶沿，
            // 不由控制台 Box 的 clipToBounds 裁切，也不压进面板内容区
            if (busy) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .padding(start = Dv.Space.float, end = Dv.Space.float)
                        .offset(y = -(maxH * sheetFrac.value - 18.dp))
                ) {
                    DeyvaNixieProgress(washFrac.coerceIn(0f, 1f))
                }
            }
            }   // ← 关闭 [r122] 的主界面容器 Box（浮层必须在它外面，否则会录进自己）

            // ---------- 「更多」（r112：动作盘） ----------
            //
            // 上一版是八行竖排（52dp 一行、右侧全是空的）+ 三个分组标题。一屏只装得下
            // 六行，后两行要滑；而每行里面其实只有五个字，剩下的宽度什么也没做。
            //
            // 现在两列方格：4 行 × 66dp 一屏全见，而且每格能容一句说明 —— 说明句是
            // 这个表里最缺的东西（"批量冲洗"到底是什么、点了会发生什么，以前全靠猜）。
            if (showMore) {
                DvSheet("更多", meta = shortLabelOf(filmVariant), liquid = navSrc,
            onDismiss = { showMore = false }) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        // [r171.9.28] 冲洗引擎：两套引擎的界面各自独立，这一格是唯一的切换口。
                        SheetGroup("引擎", 0)
                        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionCell("冲洗引擎 · ${engineKind.label}", engineKind.note) {
                                showMore = false
                                showEngine = true
                            }
                            ActionCell("捐赠", "支持开发者 · 微信 / 支付宝") {
                                showMore = false
                                showDonateSheet = true
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionCell(
                                "记住上次引擎 · " + (if (rememberEngine) "开" else "关"),
                                if (rememberEngine) "关后每次启动回到 Deyva 引擎"
                                else "开后启动恢复上次所用引擎",
                            ) {
                                rememberEngine = !rememberEngine
                                EngineKind.setRemember(ctx, rememberEngine)
                                status = if (rememberEngine) "已开启记忆：启动恢复上次引擎"
                                else "已关闭记忆：下次启动进 Deyva 引擎"
                            }
                            EmptyCell()
                        }
                        SheetGroup("输出", 1)
                        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionCell("分享成片", "把当前预览发出去") {
                                showMore = false
                                val p = preview
                                if (p == null) { status = "暂无可分享的成片，请先冲洗照片" } else {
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
                                                .onFailure { e ->
                                                    Diagnostics.notice(ctx, "分享失败：没有能接收分享的应用", "share")
                                                }
                                        }.onFailure { e ->
                                            Diagnostics.notice(ctx, "分享失败：成片编码失败", "share")
                                        }
                                    }.start()
                                    status = "正在准备分享成片…"
                                }
                            }
                            ActionCell("复制到相册", "按胶片命名存一份") {
                                showMore = false
                                val bmp = preview
                                if (bmp != null) {
                                    val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                                        .format(java.util.Date())
                                    val nm = "Deyva_${labelOf(filmVariant).replace(" ", "")}_$stamp"
                                    val meta = "胶片: ${labelOf(filmVariant)} · 相纸: ${labelOf(printVariant)}\n" +
                                        "曝光: ${"%.1f".format(exposureEv)} EV\n复制自 Deyva 预览"
                                    val r = Exporter.encodeAndSave(ctx, bmp, ExportFormat.PNG, "sRGB", 100, true, nm, meta)
                                    status = if (r.first) "已复制一份到相册" else "复制失败"
                                } else status = "暂无成片可复制"
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionCell("批量冲洗", "一次导入多张") {
                                showMore = false
                                showBatch = true
                            }
                            EmptyCell()
                        }
                        SheetGroup("配方", 2)
                        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionCell("保存配方", "当前全部参数存成一套") {
                                showMore = false
                                showSaveRecipe = true
                            }
                            ActionCell("我的配方 · ${recipes.size}", "应用 / 改名 / 删除") {
                                showMore = false
                                recipes = RecipeStore.load(ctx, engineKind.id)
                                showRecipeList = true
                            }
                        }
                        SheetGroup("应用", 3)
                        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionCell("导入原始文件", "RAW / TIFF") {
                                showMore = false
                                onPickFile()
                            }
                            ActionCell("诊断日志", "色相与渲染记录") {
                                showMore = false
                                openDiagnostics()
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionCell("开源组件", "DA-V2 · Shitsukan · 光谱 · 字体") {
                                showMore = false
                                showOssLab = true
                            }
                            EmptyCell()
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionCell("关于 Deyva", "版本、签名与许可") {
                                showMore = false
                                showAbout = true
                            }
                            // 清空全部调整、不可逆 —— 它是这张表里唯一带代价的动作，
                            // 放在最后一格、标红，且仍然要过二次确认。
                            ActionCell("恢复默认参数", "清空全部调整", danger = true) {
                                showMore = false
                                showResetConfirm = true
                            }
                        }
                    }
                    Hairline(alpha = 0.06f)
                    Row(
                        Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("DEYVA · FILM LAB", color = Dv.label3, fontSize = 11.sp,
                            letterSpacing = 1.6.sp)
                        Spacer(Modifier.weight(1f))
                        Text("作者 Vetus", color = Dv.label3, fontSize = 11.sp, letterSpacing = 0.4.sp)
                    }
                }
            }
        }
    }

    // ===== FotoFilm 导出（r171.9.28）=====
    //
    // 只做"冲洗好的一张照片"：JPEG / PNG / 真 16 位 TIFF。没有 HDR 增益图、没有
    // 线性 DNG —— 那些是 Deyva 引擎输出域的东西，Fotufilm 的模型里没有对应概念。
    if (showFotuExport) {
        var fotuFmt by remember { mutableStateOf(0) }
        fun runFotuExport() {
            if (fotuExporting) return
            val src = srcUri
            if (src == null) { status = "还没有照片"; return }
            fotuExporting = true
            DepthBokehGuard.busy = true
            status = "FotoFilm 正在冲洗…"
            sheetScope.launch {
                var bmp: Bitmap? = null
                try {
                    bmp = withContext(Dispatchers.IO) {
                        // 优先按档案尺寸解码原图；RAW 解不了就退回当前预览。
                        decodeFotuSource(ctx, src) ?: preview
                    }
                    val srcBmp = bmp ?: run {
                        status = "导出失败：读不到源图"
                        return@launch
                    }
                    val filmName = FotufilmCatalog.film(fotuCfg.filmId)?.name ?: fotuCfg.filmId
                    val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                        .format(java.util.Date())
                    val name = "DeyvaFoto_${filmName.replace(" ", "")}_$stamp"
                    val meta = "引擎: FotoFilm · 胶片: $filmName · 介质: " +
                        FotufilmEngine.mediumLabel(fotuCfg.mediumId)
                    // [r171.9.107] 与 FotoFilm 批量/预览同口径：开源色彩 + 深度虚化，
                    // 否则引擎二预览有这些效果而单张导出整张漏掉。
                    val ossNow = OssPrefs.load(ctx)
                    val hasPost = OssColorLab.active(ossState, ossImported, ossPaperBands) ||
                        (ossNow.depthBokeh && ossNow.depthAperture <= 16f)
                    if (fotuFmt == 1 && !hasPost) {
                        val f16 = withContext(Dispatchers.Default) {
                            FotufilmEngine.render16(ctx, srcBmp, fotuCfg)
                        }
                        if (f16 == null) {
                            status = "FotoFilm 16 位失败：" + (FotufilmEngine.lastError ?: "未知原因")
                            return@launch
                        }
                        val ok = withContext(Dispatchers.IO) { Exporter.saveTiff16(ctx, f16, true, name) }
                        status = if (ok) "已导出 ${f16.w}×${f16.h}（TIFF · 16 位）" else "导出失败"
                        Diagnostics.log("fotu", "export16 ok=$ok ${f16.w}x${f16.h} frame=${fotuCfg.printFrame} diff=${fotuCfg.diffusionFamily}")
                    } else {
                        val out = withContext(Dispatchers.Default) {
                            FotufilmEngine.render(ctx, srcBmp, fotuCfg)
                        }
                        if (out == null) {
                            status = "FotoFilm 冲洗失败：" + (FotufilmEngine.lastError ?: "未知原因")
                            return@launch
                        }
                        val finalBmp = withContext(Dispatchers.IO) {
                            val g = OssColorLab.applyFromPrefs(ctx, out, fullRes = true)
                            if (g !== out) out.recycle()
                            val p = applyPhotoDepthBokeh(ctx, g, ossNow)
                            if (p !== g) g.recycle()
                            p
                        }
                        val w = finalBmp.width; val h = finalBmp.height
                        if (fotuFmt == 1) {
                            val ok = withContext(Dispatchers.IO) {
                                Exporter.saveTiff16FromBitmap(ctx, finalBmp, true, name)
                            }
                            finalBmp.recycle()
                            status = if (ok) "已导出 $w×$h（TIFF · 16 位）" else "导出失败"
                            Diagnostics.log("fotu", "export16 ok=$ok ${w}x${h} post=$hasPost frame=${fotuCfg.printFrame} diff=${fotuCfg.diffusionFamily}")
                        } else {
                            val (ok, ext) = withContext(Dispatchers.IO) {
                                Exporter.encodeAndSave(ctx, finalBmp, ExportFormat.JPEG, "Display P3", 98, true, name, meta)
                            }
                            finalBmp.recycle()
                            status = if (ok) "已导出 $w×$h（$ext）" else "导出失败"
                            Diagnostics.log("fotu", "export ok=$ok ext=$ext ${w}x${h}")
                        }
                    }
                    showFotuExport = false
                } finally {
                    bmp?.let { if (it !== preview && !it.isRecycled) it.recycle() }
                    DepthBokehGuard.busy = false
                    fotuExporting = false
                    mainHandler.post { onDepthBokehRefresh() }
                }
            }
        }
        DvSheet("导出 · FotoFilm", meta = (FotufilmCatalog.film(fotuCfg.filmId)?.name ?: fotuCfg.filmId),
            liquid = navSrc, onDismiss = { if (!fotuExporting) showFotuExport = false }) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 8.dp)) {
                listOf("JPEG · P3", "TIFF 16 位").forEachIndexed { i, t ->
                    DvChip(t, fotuFmt == i, { fotuFmt = i }, size = 11)
                    Spacer(Modifier.width(6.dp))
                }
                Spacer(Modifier.weight(1f))
            }
            Hairline(alpha = 0.06f)
            Text(
                "胶片 ${(FotufilmCatalog.film(fotuCfg.filmId)?.name ?: fotuCfg.filmId)} · 介质 " +
                    FotufilmEngine.mediumLabel(fotuCfg.mediumId) +
                    (if (fotuCfg.exposureEv != 0f) " · ${"%+.2f".format(fotuCfg.exposureEv)} 档" else "") +
                    "\n上游 fotufilm 只按源图尺寸出片；色域随格式（JPEG 内嵌 Display P3），没有分辨率 / 色域选项。",
                color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DvGhostButton("取消") { if (!fotuExporting) showFotuExport = false }
                Spacer(Modifier.weight(1f))
                DvPrimaryButton("导出", enabled = !fotuExporting,
                    exportStyle = true) { runFotuExport() }
            }
        }
    }

    // ===== 冲洗引擎（r171.9.28）=====
    //
    // 两个选项对应两套**完全不同的界面**：切过去不是换一张皮，是换一棵面板树。
    // 所以这里只负责选，不负责迁移参数 —— 两边的参数各自留着，切回来还是上次调的那样。
    if (showEngine) {
        // [第 9 轮 P0-6 / P1-3] 自绘皮肤弹层：skin_panel_body 根底 + 28dp 顶角 + track 拖手，
        // 铭牌与冲洗页同款透明细框；右上 ic_sub_close 是唯一关闭出口，删除底部重复「关闭」。
        DvSheet("选择引擎", meta = engineKind.label, liquid = navSrc, skin = true,
            onDismiss = { showEngine = false }) {
            val options = listOf(
                EngineKind.DEYVA to "胶片 · 相纸 · 影调 · 调校；含片边、日期后背、暗房与 HDR/DNG 导出",
                EngineKind.FOTU to "胶片档案 · 输出介质 · 场景光源；颗粒与光晕随档案烘焙",
            )
            options.forEachIndexed { idx, (kind, desc) ->
                EngineNameplate(
                    index = idx, kind = kind, desc = desc,
                    selected = kind == engineKind,
                    fotuReady = fotuReady,
                    fotuUnavailableReason = fotuUnavailableReason,
                ) {
                    if (kind != engineKind) {
                        EngineChoice.set(ctx, kind)
                        status = "已切换到${kind.label}"
                        showEngine = false
                    }
                }
            }
            Text(
                "两个引擎的参数互不相通：各自记住自己的调整，存配方也分开列。",
                color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp),
            )
        }
    }

    // ===== 捐赠（r171.9.52）=====
    // 首次进入的版本提示：只弹一次，关闭即落盘；更多页入口随时可再看。
    if (showDonate) {
        DvSheet(DonateCopy.TITLE, meta = "支持开发者", liquid = navSrc,
            onDismiss = { showDonate = false; markDonateShown(ctxHere) }) {
            DonateIntro()
            Spacer(Modifier.height(8.dp))
            ActionRow(DonateCopy.ACTION) {
                showDonate = false
                markDonateShown(ctxHere)
                showDonateSheet = true
            }
            ActionRow(DonateCopy.DISMISS) {
                showDonate = false
                markDonateShown(ctxHere)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    if (showDonateSheet) {
        DvSheet("捐赠 · 支持开发者", meta = "自愿", liquid = navSrc,
            onDismiss = { showDonateSheet = false }) {
            DonateContent()
            Spacer(Modifier.height(8.dp))
            ActionRow("关闭") { showDonateSheet = false }
        }
    }

    // ===== 关于（r30）=====
    // 许可证全文与构建校验都在这里落地。以前这一项只往 status 写一行版本号，
    // 4.5 秒后自动消失 —— 等于"关于"页什么也没告诉用户。
    if (showAbout) {
        AboutSheet(ctx, liquid = navSrc,
            resetOnImport = resetOnImport,
            onResetOnImport = { v ->
                resetOnImport = v
                ctx.getSharedPreferences("lab_prefs", Context.MODE_PRIVATE)
                    .edit().putBoolean("resetOnImport", v).apply()
            }) { showAbout = false }
    }

    // ===== 重置确认（r19 / r112 统一表）=====
    // 这个 ↺ 现在会清掉全部可调项，误触一次代价太高，所以先亮清楚"会清什么"再动手。
    // 形态与「更多」同一套 DvSheet：贴在拇指落点上，不挡画面中间。
    if (showResetConfirm) {
        DvSheet("恢复默认参数", meta = shortLabelOf(filmVariant), liquid = navSrc,
            onDismiss = { showResetConfirm = false }) {
            val resetDesc = if (engineKind == EngineKind.FOTU)
                "会清空：FotoFilm 全部参数（曝光/影调/色彩/冲洗/颗粒/光晕/镜头/相纸/光学/边框）。\n胶片与介质保留。"
            else
                "会清空：曝光与影调 · 裁剪/拉直/转向/翻转 · 片边与日期后背 · 暗房滤片与预闪 · 相机 · 色彩模式。\n胶片与相纸的选择保留。"
            Text(resetDesc,
                color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp))
            Spacer(Modifier.height(8.dp))
            Hairline(alpha = 0.06f)
            ActionRow("恢复默认参数", danger = true) {
                showResetConfirm = false
                resetAllAdjustments()
                status = "已恢复默认参数，胶片与相纸保持不变"
            }
            Hairline(alpha = 0.06f)
            ActionRow("取消") { showResetConfirm = false }
        }
    }

    // ===== 配方对话框（r11 第 0 批）=====
    if (showSaveRecipe) {
        SaveRecipeDialog(
            defaultName = "${labelOf(filmVariant)} + ${labelOf(printVariant)}",
            liquid = navSrc,
            onDismiss = { showSaveRecipe = false },
            onSave = { name ->
                val snap = if (engineKind == EngineKind.FOTU) FotufilmRecipe.snapshot(fotuCfg) else recipeSnapshot()
                val rec = RecipeStore.add(ctx, name, snap, engineKind.id)
                recipes = RecipeStore.load(ctx)
                showSaveRecipe = false
                status = if (rec != null) "已保存配方「${rec.name}」" else "保存配方失败（详见日志）"
            },
        )
    }
    if (showRecipeList) {
        RecipeListDialog(
            recipes = recipes,
            liquid = navSrc,
            onDismiss = { showRecipeList = false },
            onApply = { r ->
                if (engineKind == EngineKind.FOTU) {
                    val before = fotuCfg
                    fotuCfg = FotufilmRecipe.apply(r.snapshot, before)
                    status = "已应用配方「${r.name}」"
                } else {
                    status = if (applyRecipe(r.snapshot)) "已应用配方「${r.name}」" else "配方数据损坏，未应用"
                }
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
            liquid = navSrc,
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
        // [r112] 导出不再是一个 Material 对话框。
        //
        // 它原来是一张居中的卡片：圆角、内边距、"完成 / 取消"两个 Material 文字按钮 ——
        // 没有一样是这套界面的语汇。而卡片里装着 5 个格式瓦片、尺寸、色彩、质量、命名
        // token、存储位置，那是一整页的量，塞进卡片只能靠 620dp 硬上限 + 滚动条。
        // 现在是一整屏：顶栏（返回 + 源片尺寸）、可滚的中间、钉住的底栏。
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f))
                .iosTap(pressDim = 1f) { if (!exporting) showExport = false },
            contentAlignment = Alignment.BottomCenter,
        ) {
            // [r114] 整屏浮层也跟着浮起来：左右 8dp、底 8dp、28dp 圆角、外投影。
            // 它和主界面控制面板、DvSheet 现在是同一张卡片 —— 打开导出时，
            // 底下那层控制面板的形状不会"换一个形状"，只是换了一张脸。
            // [r148.2] 导出浮层从 94% 收到 82%，左右各让 20dp。
            //
            // 一页设置撑满整屏时，顶栏贴着状态栏、底栏贴着手势条，读起来像
            // 另一个 App 的"设置页"，而不是从控制面板升起来的一张表。收到
            // 82% 之后它是一张**卡片**：四周留出机身的黑，圆角也终于看得见。
            // [第 9 轮 P0-6 / §2.6.4] 导出弹层只换皮、不改布局/字段/48dp 行高：
            // 根底改 skin_panel_body 同源金属 + 28dp 顶角 + 顶部 1dp track 高光。
            SkinPageSurface(
                Modifier.fillMaxWidth().fillMaxHeight(0.90f)
                    .clickable(remember { MutableInteractionSource() }, indication = null) {},
                topCorner = 28.dp,
            ) {
                Column(Modifier.fillMaxWidth().fillMaxHeight().clipToBounds()) {
                    Box(Modifier.fillMaxWidth().height(1.dp)
                        .background(Dv.track.copy(alpha = 0.55f)))
                if (exporting) {
                    // [r15] 导出进度重做。旧版是 Material 对话框里塞一张玻璃卡片：
                    // 一条 4dp 的条 + 「✓ ● ○」三个字符 + 五段 9sp 中文横排，
                    // 字号小到要凑近看，字符状态和标签还分两行，读起来像日志而不是进度。
                    //
                    // 新版按"仪表 + 轨道"两段组织：
                    //   · 上段是读数：等宽大字「3/5」+ 右侧百分比，一眼知道到哪；
                    //   · 下段是一条贯穿的五点轨道，已过点实心、当前点带光环、未到点灰，
                    //     步名只在下方出一行（"正在印相…"），不再五个小字挤一排。
                    val doneN = progress.count { it.done }
                    val total = progress.size.coerceAtLeast(1)
                    val frac by animateFloatAsState(doneN.toFloat() / total, fluidSpec(reduceMotion))
                    val cur = progress.firstOrNull { it.active }?.label
                    val allDone = doneN == total
                    // 冲洗进度页（r113）。
                    //
                    // 不再是"玻璃卡片 + 五点轨道"：那是一个仪表盘，读的是"第几步"；
                    // 真正想知道的是"还要多久、现在在干什么"。所以改成一张**工单**：
                    // 上面一行文件名（等宽），中间一个占比很大的数字，下面五步竖排成
                    // 一张清单 —— 已完成的划白、正在做的标红、没到的压暗。
                    Column(Modifier.fillMaxWidth().weight(1f)
                        .padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("冲洗", color = Dv.accent, fontSize = 11.sp, fontFamily = Dv.mono,
                                letterSpacing = 1.4.sp)
                            Spacer(Modifier.weight(1f))
                            Mono(if (allDone) "完成" else "${doneN * 100 / total}%",
                                color = if (allDone) Dv.label1 else Dv.accent, size = 11f)
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(exportInfo, color = Dv.label1, fontSize = Dv.Type.body.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(22.dp))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Mono("$doneN", color = Dv.label1, size = 52f, weight = FontWeight.Light)
                            Text("/$total", color = Dv.label3, fontSize = Dv.Type.title.sp,
                                modifier = Modifier.padding(start = 4.dp, bottom = 10.dp))
                        }
                        // [导出进度条辉光 v2] 36dp 辉光管，吃掉原 14+2+20=36dp 占位，零布局变化
                        DeyvaNixieProgress(frac.coerceIn(0f, 1f))
                        Hairline(alpha = 0.08f)
                        progress.forEachIndexed { i, st ->
                            val lit = st.done || st.active
                            Row(
                                Modifier.fillMaxWidth().height(34.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Mono("%02d".format(i + 1),
                                    color = if (st.active) Dv.accent else if (st.done) Dv.label2 else Dv.label4,
                                    size = 11f, modifier = Modifier.width(30.dp))
                                Text(st.label,
                                    color = if (st.active) Dv.label1 else if (st.done) Dv.label2 else Dv.label4,
                                    fontSize = Dv.Type.body.sp,
                                    fontWeight = if (st.active) FontWeight.Medium else FontWeight.Normal)
                                Spacer(Modifier.weight(1f))
                                if (st.active && !allDone) {
                                    // 当前步：3×12 的朱红竖条
                                    Box(Modifier.width(3.dp).height(12.dp).background(Dv.accent))
                                } else if (st.done) {
                                    Text("完成", color = Dv.label3, fontSize = 11.sp)
                                }
                            }
                            if (i != progress.lastIndex) Hairline(alpha = 0.05f)
                        }
                        val ok = exportOk
                        Spacer(Modifier.height(14.dp))
                        if (!allDone) Text("正在进行${cur ?: "冲洗"}…",
                            color = Dv.label2, fontSize = 12.sp, letterSpacing = 0.2.sp)
                        when (ok) {
                            true -> Text("已加入${if (exportInfo.contains("照片")) "“照片”" else "文件"}。",
                                color = Dv.label2, fontSize = 12.sp)
                            false -> Text("导出失败，请通过「诊断」导出日志", color = Dv.red, fontSize = 12.sp)
                            else -> {}
                        }
                        Spacer(Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth()
                        .padding(start = Dv.Space.gutter, end = Dv.Space.gutter, bottom = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DvGhostButton(if (exporting) "后台继续" else "取消") { showExport = false }
                        Spacer(Modifier.weight(1f))
                        DvPrimaryButton("完成", enabled = true) {
                            showExport = false; exporting = false
                        }
                    }
                } else {
                    Column {
                        ExportPanel(
                            // [r19] 这里原来显示 "IMG_72031 · 1张" —— 那个 IMG_ 号是当场随机
                            // 生成的，既不是文件名（文件名在下面按命名 token 拼）也不是时间，
                            // 还永远写着"1张"。换成源片的真实像素尺寸：唯一有信息量的一项。
                            imgName = if (sourceW > 0 && sourceH > 0) "$sourceW×$sourceH" else "—",
                            sourceW = sourceW, sourceH = sourceH,
                            nativeW = nativeW, nativeH = nativeH,
                            // [r11 第 4 批] 命名 token 的三份取值。直扫底片时相纸位写 film-scan：
                            // 那份文件确实没有经过相纸，名字里不该出现纸名。
                            srcName = srcName, filmName = labelOf(filmVariant),
                            printName = if (effectiveScan) "film-scan" else labelOf(printVariant),
                            onExport = { fmt, color, sizeL, q, saveDest, stem, onDone ->
                                val eng = engine; val sess = session
                                if (eng == null || sess == 0L) { status = "引擎未就绪，无法导出"; onDone(); return@ExportPanel }
                                exporting = true; exportOk = null
                                exportInfo = "$stem.${fmt.ext}"
                                DepthBokehGuard.busy = true
                                Thread {
                                    // 重建引擎会换掉 eng/session，导出后续每一步都必须跟着换。
                                    // 以前这里捕获的是外层的 val，设备丢失重建后继续用旧句柄。
                                    // 声明在 try 之外：finally 里的长边还原也要用新句柄。
                                    var curEng: SpektraEngine = eng
                                    var curSess: Long = sess
                                    try {
                                        // [r20] HEIF 容器里没有 ICC 的位置，像素只能按 sRGB 解释：
                                        // 这一项固定用 sRGB 渲染（面板里也把"色彩"藏了），
                                        // 否则 P3 的像素会被相册当 sRGB 显示，整体偏灰。
                                        val renderColor = if (fmt == ExportFormat.HEIF) "sRGB" else color
                                        Diagnostics.log("export", "开始导出 fmt=${fmt.label} color=$renderColor size=$sizeL q=$q dest=$saveDest stem=$stem")
                                        // [r5] 导出原来在裸线程里直接用主会话渲染，与预览渲染并发跑在
                                        // 同一个 VkDevice 上（GPU 挂起的一个来源）。收进闸门串行执行。
                                        //
                                        // [r40] 渲染**之前**先按设备能力判定，绝不先试一次会顶破
                                        // SSBO 的 full：在部分 Adreno 上那不是报错，是设备丢失。
                                        // 预算够时 plan 为 null，full 就是源图 = 相机原生分辨率。
                                        val ratios = overscanRatios(
                                            eng, sess, sourceW, sourceH, overscanActive && !forceNoOverscan)
                                        val exportArea = ratios.area
                                        val targetEdge = if (sizeL == "全尺寸") 0
                                                         else sizeL.toIntOrNull() ?: 0
                                        val plan = GpuBudget.planExport(
                                            eng, sourceW, sourceH, ratios.kept, exportArea, targetEdge)
                                        var exportNote: String? = plan?.note
                                        // [r40.2] 「这次要渲染多大的画布」必须写在最前面：
                                        // 导出失败时，这一行是唯一能回推的账。片边画布的面积
                                        // 是 源 × 裁剩 × 画布/帧，三个数都来自 live 布局，
                                        // 所以全尺寸的画布在渲染之前就能算出来。
                                        val plannedCanvasPx =
                                            (sourceW.toDouble() * sourceH * ratios.kept * exportArea).toLong()
                                        Diagnostics.log("export", "预算输入：画布 " +
                                            "${"%.1f".format(plannedCanvasPx / 1e6)}MP" +
                                            "（源 ${sourceW}x$sourceH 裁剩×${"%.3f".format(ratios.kept)} " +
                                            "片边×${"%.3f".format(exportArea)}） " +
                                            "${GpuBudget.learnedNote()} " +
                                            "单块=${GpuBudget.usableRangeBytes(eng) / 1048576}MiB")
                                        // [r40.6] 这行以前会写"分带"，但引擎侧的分带在 r40.5 已经
                                        // 撤回了（执行器丢带）。留着会让人以为走了另一条路，
                                        // 排查时反而被它带偏 —— 日志里只能写真实发生的事。
                                        Diagnostics.log("export", "渲染路径：整帧 " +
                                            "${"%.1f".format(plannedCanvasPx / 1e6)}MP（丢写会在渲染后逐行补全）")
                                        if (exportNote != null) Diagnostics.log("export", "预算判定：$exportNote")

                                        // 渲染失败时把**异常里的原文**留下来：设备丢失的判据
                                        // 就在这句话里（VkResult -4），而 eng.lastError() 有时
                                        // 已经被下一次调用冲掉。
                                        var lastRenderErr: String? = null

                                        // 导出要下发的完整配方：预览那套（含片边、颗粒、印相）
                                        // + 导出自己的色彩空间。
                                        //
                                        // 用**替换**而不是追加：JSON 里出现两个 output_color_space
                                        // 键时，行为取决于引擎的解析器（取第一个还是最后一个），
                                        // 这种"靠解析器实现细节"的写法不该出现在导出链上。
                                        fun exportDelta(): String {
                                            val base = buildDelta()
                                            val swapped = base.replace(
                                                "\"output_color_space\":\"$canvasGamut\"",
                                                "\"output_color_space\":\"$renderColor\"")
                                            return swapped.trimEnd().removeSuffix("}") +
                                                ",\"output_cctf_encoding\":true}"
                                        }

                                        fun renderExportFrame(tier: String, edge: Int): Frame16? =
                                            withEngineGate(60000L, "export $tier") {
                                                setStep(1, true, false); setStep(2, false, true)
                                                // [r171.13] 顺序很要紧，片边就是丢在这一步。
                                                //
                                                // 1) 先定尺寸。改 `preview_long_edge` 会让引擎丢掉
                                                //    整个 live 档缓存，片边布局也随之作废。
                                                // 2) 再下发**完整配方**。以前这里只发色彩，靠预览
                                                //    留下的参数出图；尺寸一变，片边要按新帧重排，
                                                //    而重排只在收到 overscan_* 字段时才发生 ——
                                                //    少这一步，成品就是"没有片边的照片"，
                                                //    日志里正是 `EXPLAYOUT {"valid":false}`。
                                                // 3) 色彩在最后覆盖：buildDelta 按预览写 sRGB，
                                                //    导出可能是 P3 / ProPhoto，同键后者覆盖前者。
                                                if (edge > 0) runCatching {
                                                    curEng.setParams(curSess, "{\"preview_long_edge\":$edge}")
                                                }
                                                runCatching {
                                                    curEng.setParams(curSess, exportDelta())
                                                }.onFailure {
                                                    Diagnostics.log("export", "配方下发失败（继续用上一帧参数）：${it.message}")
                                                }
                                                try {
                                                    curEng.renderFrame(curSess, tier)
                                                } catch (t: Throwable) {
                                                    // [r40.2] 设备丢失时 renderFrame 是**抛异常**而不是
                                                    // 返回 null（日志里那句 "Vulkan compute dispatch
                                                    // failed (VkResult -4)" 就是这么来的）。以前这个
                                                    // 异常一路穿到最外层 catch，于是下面"设备丢失 → 重建
                                                    // 引擎 + 把这次的画布尺寸记成死线"那段成了死代码，
                                                    // 每次失败都白白重启一次而不长记性。
                                                    Diagnostics.log("export", "renderFrame($tier) 抛异常：${t.message}")
                                                    lastRenderErr = t.message
                                                    null
                                                }
                                                // [r171.12] 这里**不再**把 preview_long_edge 还原成 1280。
                                                // 引擎改这个值会丢弃整个 live 档缓存（image 要重建、
                                                // 负片要重develop），而 HDR 高光帧紧接着还要在同一个
                                                // 档位与长边上重印一次 —— 中间的还原会让它变成一次
                                                // 完整的重新 develop（大画布上多花 5 秒以上）。
                                                // 还原统一放到导出线程的 finally（连同印相曝光一起），
                                                // 所有 return@Thread 的失败出口也就都覆盖到了。
                                            }

                                        // 真要渲的画布像素：预算判过档就按降档后的长边折算，
                                        // 否则就是原尺寸。失败时记进死线的必须是**这个**数，
                                        // 不是"本来想要的那个"—— 否则一次降档失败会把上限
                                        // 压得比实际需要更低。
                                        val srcLongEdge = maxOf(sourceW, sourceH).toDouble()
                                        val attemptCanvasPx = if (plan == null) plannedCanvasPx else {
                                            val k = plan.liveEdge / srcLongEdge
                                            (plannedCanvasPx * k * k).toLong()
                                        }

                                        // [r40.5] 导出前把渲染池里的空闲块还给驱动。
                                        //
                                        // 池只复用、不归还：一块平面出了作用域，显存仍然留着
                                        // 等下一次同尺寸请求。预览时这是对的取舍，但导出前它
                                        // 就变成了"这张照片能不能导出"的变量 —— 前面那几十张
                                        // 缩略图、几次胶片预览留下的块，会和 full 要的块叠在
                                        // 一起。同一张 ARW 有时能导、有时 2.9 秒 VkResult -4，
                                        // 差的就是这里。
                                        val freedBytes = runCatching { curEng.trimPool() }.getOrDefault(0L)
                                        Diagnostics.log("export", "显存整理：释放 " +
                                            "${freedBytes / 1048576}MiB 空闲块；${poolSummary(eng)}")

                                        // [r171.12] 主图实际用的档位与长边，留给 HDR 高光帧。
                                        //
                                        // 高光帧原先是写死的 `renderFrame/reprintFrame("full")`。
                                        // 但 `preview_long_edge` 只作用于 **live** 档 —— full 永远
                                        // 是源图分辨率。于是"预算把主图降到 live/3749、高光帧却回
                                        // full 渲 3988×2664"时，片边画布从 10.6 MP 涨到 12.0 MP
                                        // （144 MB），在 128 MiB 的 maxStorageBufferRange 上直接
                                        // 报 `spk_overscan_canvas: buffer exceeds ...`，整个 HDR
                                        // 导出失败。高光帧必须与主图同档同边，否则两张尺寸还对不上，
                                        // 增益图本身就是错的。
                                        var usedTier = plan?.tier ?: "full"
                                        var usedEdge = plan?.liveEdge ?: 0
                                        var fullFrame = renderExportFrame(usedTier, usedEdge)
                                        if (fullFrame == null) {
                                            val firstErr = lastRenderErr ?: curEng.lastError()
                                            if (GpuBudget.isDeviceLost(firstErr)) {
                                                // [r171.13] 设备丢了 ≠ 这个尺寸装不下。
                                                //
                                                // VkResult -4 是**这颗 VkDevice 坏了**：同一设备上
                                                // 任何 dispatch 都会失败，包括小尺寸。所以正确的处置是
                                                // 重建引擎后**按同一尺寸再试一次**，而不是把尺寸记成
                                                // 死线再报错放弃。
                                                //
                                                // 以前这里 `noteCanvas(attemptCanvasPx, false)` 之后
                                                // 直接 return：用户那张 12.6 MP 的 sRGB PNG 导出失败，
                                                // 死线被永久压到 10 MP，此后每一次导出（包括"全尺寸"）
                                                // 都被算成"本机安全上限 115 MiB"，只能出 2961 长边。
                                                // 重启无效 —— 死线持久化在 SharedPreferences。
                                                Diagnostics.log("export", "设备丢失（$firstErr），" +
                                                    "画布 ${"%.1f".format(attemptCanvasPx / 1e6)}MP 不作为尺寸上限；" +
                                                    "重建引擎后按原尺寸重试")
                                                lastRenderErr = null
                                                recoverRender("导出时设备丢失")
                                                val e2 = engine
                                                val s2 = session
                                                if (e2 != null && s2 != 0L) {
                                                    curEng = e2
                                                    curSess = s2
                                                    fullFrame = renderExportFrame(usedTier, usedEdge)
                                                    if (fullFrame != null) {
                                                        Diagnostics.log("export", "重建引擎后重试成功 " +
                                                            "${fullFrame.w}x${fullFrame.h}")
                                                    } else {
                                                        Diagnostics.log("export", "重建引擎后重试仍失败：" +
                                                            "${lastRenderErr ?: e2.lastError()}")
                                                    }
                                                } else {
                                                    Diagnostics.log("export", "重建引擎失败，会话未换新")
                                                }
                                            } else {
                                                // 尺寸/资源类失败：这才是"这个画布装不下"的证据。
                                                GpuBudget.noteCanvas(attemptCanvasPx, false)
                                                Diagnostics.log("export", "首次渲染失败（$firstErr），" +
                                                    "画布 ${"%.1f".format(attemptCanvasPx / 1e6)}MP 记为死线")
                                            }
                                        }
                                        if (fullFrame == null) {
                                            // 预算算漏了（例如布局还没生成）：降一档重试一次，不逐级探
                                            val retryEdge = (((plan?.liveEdge ?: maxOf(sourceW, sourceH)) * 3) / 4)
                                                .coerceIn(640, 16384)
                                            Diagnostics.log("export", "降到 $retryEdge 长边重试")
                                            usedTier = "live"
                                            usedEdge = retryEdge
                                            fullFrame = renderExportFrame(usedTier, usedEdge)
                                            if (fullFrame != null) {
                                                exportNote = "GPU 预算不足，本次按 $retryEdge 长边渲染"
                                            }
                                        }
                                        // 首次渲染与"降一档重试"都失败时，fullFrame 是 null。
                                        // 以前这里直接 `fullFrame!!`，NPE 被最外层的
                                        // `catch (e: Exception)` 收成一句「导出失败：null」，
                                        // 真正的失败原因（lastRenderErr）反而丢了。先在这里
                                        // 收口，把引擎给的错误原样交给用户。
                                        if (fullFrame == null) {
                                            val why = lastRenderErr ?: curEng.lastError() ?: "未知原因"
                                            Diagnostics.log("export", "全尺寸渲染失败：$why")
                                            exportOk = false
                                            status = "导出失败：全尺寸渲染失败（$why）"
                                            onDone()
                                            return@Thread
                                        }
                                        // [r171.13] 片边校验：布局无效 = 这一帧没排上片边。
                                        //
                                        // 片边不是"画上去的一圈纹理"，它是引擎按**当前帧尺寸**
                                        // 排出来的版（片门、齿孔、边码位置都随尺寸重算）。尺寸一变
                                        // 布局就作废，而重排只在收到 overscan_* 字段时发生 ——
                                        // 以前导出只发色彩，于是渲染完 `EXPLAYOUT {"valid":false}`，
                                        // 成品是一张**没有片边**的照片，用户看到的就是这个。
                                        //
                                        // renderExportFrame 已经改成先发尺寸再发完整配方，
                                        // 这里再兜一次底：无效就重下发一次配方并重渲一帧。
                                        if (overscanActive && !forceNoOverscan) {
                                            val lay = runCatching {
                                                curEng.overscanLayout(curSess)
                                            }.getOrNull() ?: ""
                                            if (lay.contains("\"valid\":false")) {
                                                Diagnostics.log("export", "片边布局无效，重下发配方后重渲一帧")
                                                runCatching { curEng.setParams(curSess, buildDelta()) }
                                                val again = renderExportFrame(usedTier, usedEdge)
                                                val cur0 = fullFrame
                                                if (again != null && cur0 != null &&
                                                    again.w == cur0.w && again.h == cur0.h) {
                                                    fullFrame = again
                                                    val lay2 = runCatching {
                                                        curEng.overscanLayout(curSess)
                                                    }.getOrNull() ?: ""
                                                    Diagnostics.log("export", "片边重排后 valid=" +
                                                        if (lay2.contains("\"valid\":true")) "true" else "仍为 false")
                                                    if (!lay2.contains("\"valid\":true")) {
                                                        exportNote = listOfNotNull(exportNote,
                                                            "本次片边未能生成，成品为无片边画面").joinToString("；")
                                                    }
                                                } else {
                                                    Diagnostics.log("export", "片边重渲尺寸不符，保留首帧")
                                                }
                                            }
                                        }
                                        // [r40.6] 渲染自愈 —— 这是这一串问题的正解，不是又一次试探。
                                        //
                                        // 这颗 Adreno 830 在大画布上不是"渲错"，是**有几行根本没渲**：
                                        // dispatch 返回成功，那几行的显存却从未被写过（所以整行恒 0，
                                        // 而不是欠曝）。证据是同一个 6073x4051 有三次不同的坏法：
                                        // 顶部 32% 全零、底部 15% 全零、"上下两种调子"。
                                        // 位置每次都不一样 → 说明它是**丢**出来的，不是算错的。
                                        //
                                        // 既然是丢，就可以补：渲两遍，逐行取两份里非零的那一份。
                                        // 两遍的缺口不重叠的概率很高，拼完就是完整的。万一两遍缺在同一处，
                                        // 再降一档重渲（缺口随画布变小而消失，7.7 MP 从来不缺）。
                                        // 代价是多花一次渲染的时间，换来的是"交出去的图一定是完整的"。
                                        run {
                                            val frame0 = fullFrame!!
                                            val keepW = frame0.w
                                            val keepH = frame0.h
                                            var blanks = blankRowMask(frame0)
                                            var blankCount = blanks.count { it }
                                            if (blankCount == 0) {
                                                Diagnostics.log("export", "渲染自愈：首帧完整（$keepW" + "x$keepH 无空行）")
                                            } else {
                                                Diagnostics.log("export", "渲染自愈：首帧有 $blankCount/" +
                                                    "$keepH 行从未写入（${"%.1f".format(blankCount * 100.0 / keepH)}%），" +
                                                    "同尺寸重渲并逐行合并")
                                                // 最多再渲两遍：缺口是随机丢出来的，三遍的缺口同时落在
                                                // 同一行的概率极低。每遍之前清一次池 —— 两遍若共用同一批
                                                // 已损坏的块，缺口就会落在同一处，合并也就白做。
                                                var pass = 0
                                                while (blankCount > 0 && pass < 2) {
                                                    pass++
                                                    runCatching { curEng.trimPool() }
                                                    // 补帧必须与首帧**同档同边**，否则尺寸对不上、缺口位置也换了一套
                                                    val alt = renderExportFrame(usedTier, usedEdge)
                                                    if (alt == null || alt.w != keepW || alt.h != keepH) {
                                                        Diagnostics.log("export",
                                                            "渲染自愈：第 ${pass + 1} 帧尺寸不符或失败，停止重渲")
                                                        break
                                                    }
                                                    val altBlank = blankRowMask(alt)
                                                    val filled = fillBlankRows(
                                                        frame0, alt, blanks, altBlank)
                                                    blanks = blankRowMask(frame0)
                                                    blankCount = blanks.count { it }
                                                    Diagnostics.log("export", "渲染自愈：第 ${pass + 1} 帧" +
                                                        "补上 $filled 行，剩余空行 $blankCount")
                                                }
                                            }
                                            // 剩下的缺口如果不足 1%（4000 行里的几十行），
                                            // 用邻行填平就够了 —— 这是"补全"，不是"遮盖"：
                                            // 那几十行本来就该和上下行连续，填进去没有接缝，
                                            // 却换来一个不必为它牺牲分辨率的理由。
                                            if (blankCount > 0 && blankCount * 100 <= keepH) {
                                                val healed = fillFromNeighborRows(frame0, blanks)
                                                blanks = blankRowMask(frame0)
                                                blankCount = blanks.count { it }
                                                Diagnostics.log("export", "渲染自愈：缺口不足 1%，" +
                                                    "用邻行填平 $healed 行，剩余 $blankCount")
                                            }
                                            // 缺口超过 1% 说明这个画布尺寸本身在这台机器上写不完整。
                                            // 降一档重渲，并且只接受"整帧完整"的结果：
                                            // 交一张小一点但完整的图，好过交一张大而破的。
                                            if (blankCount * 100 > keepH) {
                                                var edge = (maxOf(keepW, keepH) * 4 / 5)
                                                var fixed: Frame16? = null
                                                var tries = 0
                                                while (fixed == null && tries < 2) {
                                                    Diagnostics.log("export", "渲染自愈：$blankCount 行仍缺，" +
                                                        "降到长边 $edge 重渲")
                                                    runCatching { curEng.trimPool() }
                                                    val f = renderExportFrame("live", edge) ?: break
                                                    val bad = blankRowMask(f).count { it }
                                                    if (bad * 50 <= f.h) {
                                                        fixed = f
                                                        exportNote = "GPU 无法完整写入 ${keepW}x$keepH，" +
                                                            "本次按 ${f.w}x${f.h} 输出（完整）"
                                                        Diagnostics.log("export", "渲染自愈：${f.w}x${f.h} 完整，采用")
                                                    } else {
                                                        Diagnostics.log("export", "渲染自愈：$edge 长边仍有 $bad 行空，" +
                                                            "再降一档")
                                                        edge = (edge * 4 / 5).coerceAtLeast(640)
                                                        tries++
                                                    }
                                                }
                                                if (fixed != null) {
                                                    fullFrame = fixed
                                                    // 最终成图是在这个长边上排的版，高光帧要跟着它
                                                    usedTier = "live"
                                                    usedEdge = edge
                                                } else {
                                                    exportNote = "这台机器无法完整写入 " +
                                                        "${keepW}x$keepH，降档两次仍有缺行。已按能写出" +
                                                        "的最大尺寸导出，请检查是否有横带"
                                                    Diagnostics.log("export", "渲染自愈：降档两次仍不完整，" +
                                                        "按当前帧导出（成品可能有横带）")
                                                }
                                            }
                                        }
                                        // [r37] 导出走和预览同一条 16 bit 路径：全尺寸是断层最容易
                                        // 被看见的地方（放大看天空、看灰阶过渡），降到 8 bit 再调色
                                        // 等于把引擎算出的精度扔掉。
                                        val fullRaw = fullFrame?.toBitmap()
                                        if (fullRaw == null || fullFrame == null) { Diagnostics.log("export", "full 渲染失败 ${curEng.lastError()}"); exportOk = false; status = "导出失败：全尺寸渲染失败"; onDone(); return@Thread }
                                        val out16 = fullFrame!!
                                        setStep(2, true, false); setStep(3, false, true)
                                        Diagnostics.log("export", "full 渲染 ${fullRaw.width}x${fullRaw.height}")
                                        // [r40.2] 记住"这个尺寸跑通了"。它是死线的反证：以后只要
                                        // 有比死线更大的画布真跑通，死线就作废（可能只是当时过热）。
                                        //
                                        // [r171.13] 记的是**画布**像素，不是帧像素：死线按画布
                                        // 建立（`attemptCanvasPx`），两边单位不一致就永远清不掉
                                        // —— 片边 1.53 时帧 6.6 MP 的画布是 10 MP，用帧数去比
                                        // 10 MP 的死线，差着三分之一。
                                        GpuBudget.noteCanvas(
                                            (out16.w.toLong() * out16.h * exportArea).toLong(), true)
                                        // [r40.1] 全尺寸导出在 5780×4868 这一档出现"画面只在上半"的
                                        // 故障：画布 28 MP 时引擎的片边布局与成品尺寸对不上，需要
                                        // 引擎自己说它按什么帧、什么门幅、什么 mm/px 排的版。正常
                                        // 渲染路径每帧都会打 OVSLAYOUT，导出这条路径以前不打，所以
                                        // 出问题时只能靠猜。注意：这一句会按 **live** 档重算布局，
                                        // 必须放在 renderExportFrame 之后，否则会把全尺寸的布局冲掉。
                                        // [r40.3] 不再只在片边打开时才打这一行。引擎把每个渲染阶段的
                                        // 亮度探针攒在一条诊断串里，随片边布局报告一起吐出来；
                                        // 导出这条路径以前从不索取报告，于是"哪一阶段开始出现横带"
                                        // 永远查不到。这一句既拿到布局，也顺手把全尺寸这一帧的
                                        // 阶段探针取出来（tag^8 行剖面，能跨过任意横带）。
                                        runCatching {
                                            Diagnostics.log("export", "EXPLAYOUT " + curEng.overscanLayout(curSess).take(1200))
                                        }
                                        Diagnostics.log("export", "EXPORTDIMS tier=${usedTier} " +
                                            "edge=${usedEdge} src=${sourceW}x$sourceH " +
                                            "area=${"%.3f".format(exportArea)} " +
                                            "ssbo=${GpuBudget.usableRangeBytes(curEng) / 1048576}MiB" +
                                            "（硬 ${GpuBudget.hardRangeBytes(curEng) / 1048576}MiB，" +
                                            "${GpuBudget.learnedNote()}） " +
                                            "px=${"%.1f".format(fullRaw.width.toDouble() * fullRaw.height / 1e6)}MP")
                                        // [r40.1] 渲染后自检：把 16 bit 帧按横向切成 8 段，
                                        // 统计每段亮度均值 + "整条扫描线全为 0"的行数。全零行
                                        // 意味着这些像素**从未被写过**（不是欠曝），这是把
                                        // "画布只画了一半 / 下半截没被 dispatch 覆盖"与"画面本来
                                        // 就暗"分开的唯一硬判据，不依赖对成品的肉眼判断。
                                        // 段均 -> 8 个数就是成品的纵向剖面：正常照片各段差别不大，
                                        // 若前几段有值、后几段恒 0，问题在 GPU 写入侧；若 8 段都
                                        // 正常，问题在 Layer2 之后的编码/封装侧。
                                        runCatching {
                                            val fw = out16.w; val fh = out16.h
                                            val px16 = out16.px
                                            val rowsStep = maxOf(1, fh / 160)
                                            val colStep = maxOf(1, fw / 192)
                                            val bandN = 8
                                            val bandSum = DoubleArray(bandN)
                                            val bandCnt = LongArray(bandN)
                                            var zeroRows = 0
                                            var lastNonZero = -1
                                            var y = 0
                                            while (y < fh) {
                                                var rowMax = 0
                                                val b = (y.toLong() * bandN / fh).toInt().coerceIn(0, bandN - 1)
                                                var x = 0
                                                while (x < fw) {
                                                    val v = px16[(y * fw + x) * 4].toInt() and 0xFFFF
                                                    if (v > rowMax) rowMax = v
                                                    bandSum[b] += v.toDouble(); bandCnt[b]++
                                                    x += colStep
                                                }
                                                if (rowMax == 0) zeroRows++ else lastNonZero = y
                                                y += rowsStep
                                            }
                                            val bands = (0 until bandN).joinToString(",") { b ->
                                                "%.0f".format(if (bandCnt[b] > 0) bandSum[b] / bandCnt[b] / 257.0 else 0.0)
                                            }
                                            Diagnostics.log("export", "EXPORTCHECK ${fw}x$fh " +
                                                "段均(0-255)=$bands 全零行=$zeroRows 末非零行=$lastNonZero " +
                                                "行步=$rowsStep 列步=$colStep")
                                            // [r40.3] 静默的坏图比失败更糟。整行全 0 只可能来自
                                            // "这些像素从未被写入"，不是欠曝；一旦超过 2% 就在这里
                                            // 明说，别让用户过几天才发现照片里有横带。
                                            val zeroPct = zeroRows.toDouble() * rowsStep / fh
                                            if (zeroPct > 0.02) Diagnostics.log("export",
                                                "EXPORTWARN 约 ${
                                                    "%.0f".format(zeroPct * 100)
                                                }% 的行整行全 0（$zeroRows 条采样行）——这部分像素从未写入，" +
                                                "成品会带横带/黑边；请连同本段日志一起反馈")
                                        }
                                        // [r33] 调色必须在 HDR 封装**之前**，而且必须作用在 full 本身
                                        // 而不是放在最后对成品再套一遍：
                                        //  · gain map 是相对 SDR 主图算的，主图先调色、增益图后生成，
                                        //    两者的色温和曲线才一致；反过来做，高光会和主图对不上；
                                        //  · EXIF 里的尺寸与指纹都取自 full，晚套一层就全错位了。
                                        // 用的是和预览完全相同的 Layer2 —— 预览看到什么就导出什么。
                                        // [r37] 优先走 16 bit：全尺寸导出是断层最容易被看见的地方。
                                        // [r49] DI 的全尺寸帧同样是 Cineon 码值：先过 DI 视图
                                        // 再调色。视图之后它就是普通的 sRGB 图，后面导出的
                                        // 每一步（调色 / 尺寸 / EXIF / HDR 增益图）都不需要再
                                        // 知道"这是不是 DI"。16 bit 那条路要跳过 —— 那里面是码值。
                                        // 条件与预览/引擎同一条：DI 而且不是直扫底片。
                                        val diView = diActive && !effectiveScan
                                        val fullBase = if (diView) {
                                            val v = DiView.apply(fullRaw)
                                            if (v !== fullRaw) fullRaw.recycle()
                                            v
                                        } else fullRaw
                                        var full = if (tone.isIdentity) fullBase else
                                            (if (!diView) Layer2.apply16(out16.px, out16.w, out16.h, tone) else null)
                                                ?: Layer2.apply(fullBase, tone)
                                        // [r171.9.99] 开源色彩后处理提前到 full 生成后：普通导出和
                                        // Ultra HDR 预编码都共用 full，不能只在编码前的 out 上做，
                                        // 否则 HDR 分支会整张漏掉 Oklab / 光谱染色 / 光源白平衡。
                                        val gradedFull = ossGrade(full, fullRes = true)
                                        if (gradedFull !== full) {
                                            full.recycle()
                                            full = gradedFull
                                        }
                                        val bokehFull = applyPhotoDepthBokeh(ctx, full, ossState)
                                        if (bokehFull !== full) {
                                            full.recycle()
                                            full = bokehFull
                                        }
                                        if (!tone.isIdentity) {
                                            Diagnostics.log("export", "Layer2 已应用 ${full.width}x${full.height} " +
                                                "色温=${"%.0f".format(tone.temp)} 对比=${"%.0f".format(tone.contrast)} " +
                                                "曲线=${if (!Layer2.isLinear(tone.curveRgb)) "已改（${Layer2.pointCount(tone.curveRgb)} 点）" else "线性"} " +
                                                "暗角=${"%.0f".format(tone.vignette)}")
                                        }
                                        var out = full
                                        // 开源色彩 / 深度虚化只在 8-bit 域实现；TIFF 若继续把原始
                                        // out16 交给编码器，成品会整张漏掉这些效果。此时传 null，
                                        // 让编码器从已后处理的 out 流式写 16-bit TIFF。
                                        val has8BitPost = OssColorLab.active(ossState, ossImported, ossPaperBands) ||
                                            (ossState.depthBokeh && ossState.depthAperture <= 16f)
                                        val frame16ForExport = if (has8BitPost) null else out16
                                        // [r27] 配方文本抽成一个带尺寸入参的小函数：HDR JPEG 要在
                                        // 缩放之前就把 EXIF 算好（它走预编码字节，绕过了后面那条
                                        // 写 EXIF 的链），而普通格式要用缩放**之后**的真实像素数。
                                        val nowS = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date())
                                        val srcExif = ExifInherit.read(ctx, srcUri)
                                        fun exportMeta(mw: Int, mh: Int): String = buildString {
                                            append("胶片: ${labelOf(filmVariant)}")
                                            append(
                                                when {
                                                    effectiveScan -> " · 直扫底片（未经相纸）"
                                                    diActive -> " · 数字中间片（平扫，不经相纸）"
                                                    else -> " · 相纸: ${labelOf(printVariant)}"
                                                }
                                            )
                                            append("\n曝光: ${"%.1f".format(exposureEv)} EV")
                                            append("\n颗粒: ${"%.2f".format(StockGrain.amount(filmVariant, grainAmount))}×" +
                                                "（滑杆 ${"%.2f".format(grainAmount)} × 该片 ${"%.2f".format(StockGrain.own(filmVariant))}）")
                                            append("\n光晕: ${"%.2f".format(halationAmount)}×")
                                            append("\n移除防光晕层: ${if (antihalationRemoved) "是" else "否"}")
                                            append("\n色彩: $renderColor")
                                            // [r33] 调色摘要：一张看起来"和预览不一样"的成片，第一个
                                            // 要回答的问题就是"到底调了什么"。全零时不写这一行。
                                            if (!tone.isIdentity) {
                                                append("\n调色: 色温 ${"%.0f".format(tone.temp)}" +
                                                    " · 色调 ${"%.0f".format(tone.tint)}" +
                                                    " · 曝光 ${"%.2f".format(tone.exposure)} EV" +
                                                    " · 对比 ${"%.0f".format(tone.contrast)}" +
                                                    " · 饱和 ${"%.0f".format(tone.saturation)}")
                                                if (!Layer2.isLinear(tone.curveRgb) || !Layer2.isLinear(tone.curveR) ||
                                                    !Layer2.isLinear(tone.curveG) || !Layer2.isLinear(tone.curveB))
                                                    append(" · 曲线已调")
                                                if (tone.vignette != 0f)
                                                    append(" · 暗角 ${"%.0f".format(tone.vignette)}")
                                            }
                                            append("\n尺寸: ${mw}×${mh}")
                                            append("\n冲洗于: $nowS")
                                        }
                                        // ---- Ultra HDR JPEG：全尺寸，主图=SDR 渲染（高光恢复派生 gain map）----
                                        // [r20] 这里从"只装 HDR 字节"改成"装任何已经在别处编好的字节"：
                                        // HDR JPEG（libultrahdr）和 HEIF（HeifWriter）都是这样，后面
                                        // 保存/分享两条路共用同一份，不需要再各写一遍分支。
                                        var preEncoded: ByteArray? = null
                                        if (fmt == ExportFormat.UHDR_JPEG) {
                                            // [r29] 真·HDR：先印一张「高光帧」——同一张负片、同一台放大机，
                                            // 只把印相曝光加大 8 倍（+3 档），整张照片变暗，原本被相纸趾部
                                            // 压成纸白的那一段高光因此重新有了梯度。
                                            //
                                            // 只有 RAW 值得这么做：8bit 输入里所有"白"都是同一个 255，
                                            // 负片密度相同，第二帧印出来也是一片平，读不出任何新信息。
                                            // 那种片子照旧走单帧（曲线提亮），并在说明里讲清楚。
                                            var hdrFrame: Bitmap? = null
                                            // [r37] 高光帧也留一份 16 bit，调色要和主图走同一精度
                                            var hdrFrame16: Frame16? = null
                                            var evStep = 0.0
                                            // [r49] DI 时不开双帧：第二帧同样是 Cineon 码值，
                                            // 而主图已经过 DI 视图，两者的"纸白/趾部"参照完全不同，
                                            // 查表算出来的增益是错的（会把高光推成一片白）。DI 本来
                                            // 就是给调色用的平扫，不叠高光恢复才是对的。
                                            // [r171.11] 双帧导出要同时在堆上放两份全幅 rgba16
                                            // （每份 8 B/px）。源图放到原生分辨率以后，36.7 MP 的两帧
                                            // 是 588 MB，超过 512 MB 的堆上限 —— 那不是在"省内存"，
                                            // 是必然 OOM。装不下就只出单帧：HDR 仍然可用（引擎单帧
                                            // 合成增益图），少的是那三档高光，而不是整张导出失败。
                                            val hdrFrameFits = out16.px.size.toLong() * 2L * 2L <=
                                                Runtime.getRuntime().maxMemory() * 0.85
                                            if (photoIsRaw && !diActive && hdrFrameFits) {
                                                val pe0 = printExposure
                                                val pe1 = (pe0 * 8f).coerceIn(0.05f, 20f)
                                                evStep = Math.log((pe1 / pe0).toDouble()) / Math.log(2.0)
                                                if (evStep >= 1.0) {
                                                    hdrFrame16 = withEngineGate(120000L, "export hdr frame") {
                                                        try {
                                                            // [r171.13] 高光帧同样要按当前尺寸重排片边：
                                                            // 它和主图共用同一套布局，若这里只改尺寸不发
                                                            // 配方，增益图与主图的边码位置就对不上。
                                                            if (usedEdge > 0) runCatching {
                                                                curEng.setParams(curSess,
                                                                    "{\"preview_long_edge\":$usedEdge}")
                                                            }
                                                            runCatching { curEng.setParams(curSess, exportDelta()) }
                                                            curEng.setParams(curSess, "{\"print_exposure\":$pe1}")
                                                            // [r171.12] 必须与主图**同档同边**。
                                                            // 走 full 会绕过预算：片边画布按源图尺寸
                                                            // 重算（12.0 MP / 144 MB），在 128 MiB 的
                                                            // maxStorageBufferRange 上直接抛
                                                            // `spk_overscan_canvas: buffer exceeds ...`，
                                                            // 整张 HDR 就废了。尺寸一旦不一致，增益图
                                                            // 也会对不上，所以这一步不能省。
                                                            curEng.reprintFrame(curSess, usedTier)
                                                                ?: run {
                                                                    // 没有负片缓存（比如刚导入就导出）就退回完整渲染
                                                                    Diagnostics.log("export", "高光帧 reprint 不可用，回退完整渲染")
                                                                    curEng.renderFrame(curSess, usedTier)
                                                                }
                                                        } catch (t: Throwable) {
                                                            Diagnostics.log("export",
                                                                "高光帧渲染异常（${usedTier}/${usedEdge}）：${t.message}")
                                                            null
                                                        } finally {
                                                            // 无论成败都要把印相曝光还回去，否则接下来的
                                                            // 预览/再导出会全部偏暗
                                                            runCatching { curEng.setParams(curSess, "{\"print_exposure\":$pe0}") }
                                                            if (usedEdge > 0) runCatching {
                                                                curEng.setParams(curSess, "{\"preview_long_edge\":1280}")
                                                            }
                                                        }
                                                    }
                                                    hdrFrame = hdrFrame16?.toBitmap()
                                                    Diagnostics.log("export",
                                                        "HDR 高光帧 print_exposure $pe0→$pe1 (+${"%.2f".format(evStep)}EV) " +
                                                        "tier=$usedTier/${usedEdge} ok=${hdrFrame != null} " +
                                                        "${hdrFrame?.let { "${it.width}x${it.height}" }}")
                                                    // 尺寸对不上就不能当增益图的参照：宁可只出单帧，
                                                    // 也不要交一张亮部错位的 HDR。
                                                    val hf = hdrFrame
                                                    if (hf != null && (hf.width != full.width || hf.height != full.height)) {
                                                        Diagnostics.log("export",
                                                            "HDR 高光帧尺寸 ${hf.width}x${hf.height} " +
                                                            "与主图 ${full.width}x${full.height} 不符，改用单帧增益图")
                                                        hf.recycle()
                                                        hdrFrame = null
                                                        hdrFrame16 = null
                                                    }
                                                } else {
                                                    Diagnostics.log("export", "HDR 高光帧跳过：印相曝光已顶到 20，" +
                                                        "加不了档（$pe0→$pe1）")
                                                }
                                            } else {
                                                Diagnostics.log("export",
                                                    when {
                                                        diActive -> "HDR 单帧：数字中间片是平扫母版，不叠高光恢复"
                                                        !hdrFrameFits -> "HDR 单帧：全幅 ${out16.w}×${out16.h} 放不下两份 16 bit 帧" +
                                                            "（堆 ${Runtime.getRuntime().maxMemory() / 1048576} MiB），只出单帧增益图"
                                                        else -> "HDR 单帧：输入不是 RAW，没有超出纸白的余量可读"
                                                    })
                                            }
                                            // [r33] 高光帧也要过同一套调色。它是同一张负片、同一台
                                            // 放大机印的，只是曝光多三档 —— 扫描之后的调色当然要一致。
                                            // 只调主图会让 gain map 带着未调色的色偏，HDR 一亮起来就偏色。
                                            if (!tone.isIdentity) {
                                                val f16 = hdrFrame16
                                                val tinted = if (f16 != null)
                                                    Layer2.apply16(f16.px, f16.w, f16.h, tone) else null
                                                if (tinted != null) {
                                                    hdrFrame?.let { if (!it.isRecycled) it.recycle() }
                                                    hdrFrame = tinted
                                                    Diagnostics.log("export", "HDR 高光帧已同步调色（16 bit ${tinted.width}x${tinted.height}）")
                                                } else if (hdrFrame != null) {
                                                    // 16 bit 拿不到（不是 RAW、或渲染失败）时退回 8 bit：
                                                    // 色偏必须一致，这一点比精度重要。
                                                    val t8 = Layer2.apply(hdrFrame, tone)
                                                    if (t8 !== hdrFrame) { hdrFrame.recycle(); hdrFrame = t8 }
                                                    Diagnostics.log("export", "HDR 高光帧已同步调色（8 bit 回退）")
                                                }
                                            }
                                            // 16 bit 缓冲在 full 尺寸下是 4 字节/像素（24 MP ≈ 96 MB 的
                                            // ShortArray），调色用完立即放掉，别留到编码阶段和新分配抢内存。
                                            if (hdrFrame16 != null) hdrFrame16 = null
                                            // 高光帧必须与主图走同一套开源色彩变换，否则 HDR 增益图
                                            // 算出的亮部相对主图会偏色（尤其光源白平衡与色相旋转）。
                                            val hf0 = hdrFrame
                                            if (hf0 != null && OssColorLab.active(ossState, ossImported, ossPaperBands)) {
                                                val hf1 = ossGrade(hf0, fullRes = true)
                                                if (hf1 !== hf0) hf0.recycle()
                                                hdrFrame = hf1
                                            }
                                            // 高光帧也要走同一套深度虚化，否则 HDR 增益图算出的
                                            // 亮部失焦轮廓会和主图错位。
                                            val hf2 = hdrFrame
                                            if (hf2 != null && ossState.depthBokeh && ossState.depthAperture <= 16f) {
                                                val hf3 = applyPhotoDepthBokeh(ctx, hf2, ossState)
                                                if (hf3 !== hf2) hf2.recycle()
                                                hdrFrame = hf3
                                            }
                                            runCatching {
                                                val exif1 = Exporter.exifApp1(ctx, full,
                                                    exportMeta(full.width, full.height), srcExif,
                                                    full.width, full.height)
                                                val hb = UltraHdrJpeg.encode(full, full.width, full.height, q, exif1,
                                                    hdrFrame, if (hdrFrame != null) evStep else UltraHdrJpeg.HDR_EV_STEP,
                                                    // 增益表按相纸选：8 张相纸的纸白锚点差到 100 个码值，
                                                    // 共用一张会把换相纸的增益整体算高或算低。直扫底片没有相纸，传 null。
                                                    if (scanFilm) null else printVariant)
                                                preEncoded = hb
                                                Diagnostics.log("export", "HDR JPEG 封装 ${full.width}x${full.height} bytes=${hb.size} exif=${exif1?.size ?: 0}B 模式=${if (hdrFrame != null) "双帧 +${"%.2f".format(evStep)}EV" else "单帧合成"}")
                                            }.onFailure { e -> Diagnostics.log("export", "HDR JPEG 编码异常 ${e.message}") }
                                            hdrFrame?.let { if (!it.isRecycled) it.recycle() }
                                            if (preEncoded == null) { exportOk = false; status = "导出失败：HDR 数据获取失败"; onDone(); return@Thread }
                                        }
                                        if (sizeL != "全尺寸" && preEncoded == null) {
                                            val targetEdge = sizeL.toInt()
                                            if (maxOf(out.width, out.height) > targetEdge) {
                                                val s = targetEdge.toFloat() / maxOf(out.width, out.height)
                                                out = Bitmap.createScaledBitmap(out, (out.width * s).toInt(), (out.height * s).toInt(), true)
                                            }
                                        }
                                        // [r171.9.99] 开源色彩后处理已在 full 生成处按原分辨率完成，
                                        // 此处不再重复（HDR 预编码分支也走同一份 full）。
                                        setStep(3, true, false); setStep(4, false, true)
                                        // [r11 第 4 批] 文件名由命名 token 拼出来（原片名/胶片/相纸/日期），
                                        // 不再是 "IMG_秒数"。重名时 Exporter 会在文件目录里自动加 _2，
                                        // 相册那边由 MediaStore 自己去重 —— 都不会静默覆盖上一张。
                                        val name = stem
                                        // [r11 第 4 批] 配方详情 + 继承的拍摄信息，两条保存路径共用
                                        // （共享出去的也是成片，凭什么不带 EXIF）。EXIF 是旁路信息，
                                        // 永远不进引擎；读不到源片就退回"只写成片标签"的老行为。
                                        val meta = exportMeta(out.width, out.height)
                                        Diagnostics.log("export", "继承源片 EXIF ${srcExif.size} 条 ${srcExif.keys.take(6)}")
                                        // [r20] HEIF 必须缩放之后再编码（HeifWriter 的花费跟像素数成正比，
                                        // 先编全尺寸再缩等于白算一遍）；也不能走 Exporter.encodeBytes ——
                                        // 那条路只有一条 JPEG 编解码链，没有 HEVC。
                                        if (fmt == ExportFormat.HEIF) {
                                            val hb = HeifExport.encode(ctx, out, q, meta, srcExif)
                                            if (hb == null) {
                                                exportOk = false
                                                status = if (HeifExport.available) "导出失败：HEIF 编码失败"
                                                         else "此设备不支持 HEIF 编码（缺 HEVC 编码器）"
                                                onDone(); return@Thread
                                            }
                                            preEncoded = hb
                                            Diagnostics.log("export", "HEIF 编码 ${out.width}x${out.height} bytes=${hb.size}")
                                        }
                                        if (saveDest == 2) {
                                            // 共享：编码到缓存文件后调系统分享，不落相册/文件
                                            val f = File(ctx.cacheDir, "$name.${fmt.ext}")
                                            val hb = preEncoded
                                            val ok = runCatching {
                                                val bytes = hb ?: (Exporter.encodeBytes(out, fmt, renderColor, q, meta, srcExif, frame16ForExport)
                                                    ?: error("编码失败"))
                                                FileOutputStream(f).use { it.write(bytes) }
                                            }.isSuccess
                                            setStep(4, true, false)
                                            Diagnostics.log("export", "共享编码 ok=$ok 实际格式=${fmt.ext} ${out.width}x${out.height}")
                                            if (ok) {
                                                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
                                                val itn = Intent(Intent.ACTION_SEND).apply {
                                                    // [r20] 别再靠三元表达式数格式：ext 已经是权威的
                                                    // 扩展名，heic 之前就是在这条 if 链里被漏成 tiff 的。
                                                    type = when (fmt) {
                                                        ExportFormat.PNG -> "image/png"
                                                        ExportFormat.TIFF -> "image/tiff"
                                                        ExportFormat.HEIF -> "image/heic"
                                                        else -> "image/jpeg"
                                                    }
                                                    putExtra(Intent.EXTRA_STREAM, uri)
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                runCatching { ctx.startActivity(Intent.createChooser(itn, "分享成片")) }
                                                    .onFailure { e ->
                                                        Diagnostics.notice(ctx, "分享失败：没有能接收分享的应用", "export")
                                                    }
                                                exportInfo = "$name.${fmt.ext} · ${out.width}×${out.height} · $renderColor · 已打开分享"
                                            }
                                            exportOk = ok
                                            status = if (ok) "已导出成片（${fmt.label}·${out.width}×${out.height}）" else "导出失败"
                                        } else {
                                            val hb2 = preEncoded
                                            if (hb2 != null) {
                                                val ok = Exporter.saveBytes(ctx, hb2, fmt.ext, saveDest == 0, name)
                                                setStep(4, true, false)
                                                Diagnostics.log("export", "保存(预编码) ok=$ok ${fmt.label} ${out.width}x${out.height}")
                                                exportInfo = "$name.${fmt.ext} · ${out.width}×${out.height} · ${fmt.label} · 已存入${if (saveDest == 0) "“照片”" else "“文件”"}"
                                                exportOk = ok
                                                status = if (ok) "已导出 ${fmt.label}（${out.width}×${out.height}）" else "导出失败"
                                            } else {
                                                val (ok, actualExt) = Exporter.encodeAndSave(ctx, out, fmt, renderColor, q, saveDest == 0, name, meta, srcExif, frame16ForExport)
                                                setStep(4, true, false)
                                                Diagnostics.log("export", "保存 ok=$ok 实际格式=$actualExt ${out.width}x${out.height}")
                                                val dest = if (saveDest == 0) "照片" else "文件"
                                                exportInfo = "$name.$actualExt · ${out.width}×${out.height} · $renderColor · 已存入“$dest”"
                                                exportOk = ok
                                                status = if (ok) "已导出成片（${fmt.label}→${actualExt}·${out.width}×${out.height}）" else "导出失败"
                                            }
                                        }
                                        // [r50] 导出成功就留一条冲洗记录：胶片、相纸、曝光、
                                        // 颗粒、光晕、片边、尺寸……都在这条记录里，底部片条按钮
                                        // 打开就是这一张的完整档案。记录失败不影响"已导出"。
                                        if (exportOk == true) {
                                            runCatching {
                                                ExportStore.record(
                                                    ctx = ctx, bmp = out,
                                                    filmId = filmVariant, filmLabel = labelOf(filmVariant),
                                                    printId = if (effectiveScan || diActive) "" else printVariant,
                                                    printLabel = labelOf(printVariant),
                                                    mode = when {
                                                        effectiveScan -> "直扫底片"
                                                        diActive -> "数字中间片"
                                                        else -> "相纸"
                                                    },
                                                    exposureEv = exposureEv,
                                                    // 记**有效值**（已乘该片系数）：这条记录是"这张成片
                                                    // 用了多少颗粒"的凭证，写滑杆值会和文件名旁的
                                                    // 元数据、以及画面本身对不上。
                                                    grain = StockGrain.amount(filmVariant, grainAmount),
                                                    halation = halationAmount,
                                                    edge = if (overscanActive) osFormatShort(overscanFormat) else "—",
                                                    colorSpace = renderColor,
                                                    formatLabel = fmt.label,
                                                    destination = when (saveDest) {
                                                        0 -> "照片"; 1 -> "文件"; else -> "分享"
                                                    },
                                                    mediaUri = "",
                                                    name = "$name.${fmt.ext}",
                                                    shotInfo = photoDataLine,
                                                )
                                            }.onSuccess { rec ->
                                                if (rec != null) android.os.Handler(android.os.Looper.getMainLooper())
                                                    .post { exportsTick++ }
                                            }
                                        }
                                        val note = exportNote
                                        if (note != null) {
                                            val cur = status ?: ""
                                            if (cur.startsWith("已导出")) status = "$cur；$note"
                                        }
                                        runCatching { curEng.setParams(curSess, "{\"output_color_space\":\"sRGB\",\"output_cctf_encoding\":true}") }
                                    } catch (e: Exception) {
                                        Diagnostics.log("export", "异常 ${e.message}")
                                        exportOk = false; status = "导出失败：${e.message}"
                                    } finally {
                                        // [r171.12] 导出临时抬高的预览长边统一在这里还原：
                                        // 成功、失败、以及各处 return@Thread 都会走到这一步。
                                        // 值本来就在 1280 时引擎视为无变化，不会丢缓存。
                                        runCatching { curEng.setParams(curSess, "{\"preview_long_edge\":1280}") }
                                        DepthBokehGuard.busy = false
                                        // 导出期间预览虚化被闸门挂起，稍后补算一次让画面回到虚化态
                                        mainHandler.postDelayed({ onDepthBokehRefresh() }, 300L)
                                        onDone()
                                    }
                                }.start()
                            },
                            onClose = { showExport = false },
                        )
                    }
                }
                }   // Column(fillMaxHeight + clipToBounds)
            }       // SkinPageSurface
        }
    }

    if (showLog) {
        val eng = engine
        // [r40.1] 引擎侧的当前参数（只摘片边与几何）。诊断日志原来只有"参数 Schema"
        // ——那是字段表，不是这一张图实际生效的值；片边画幅没裁对、留白算错的时候，
        // 唯一能定位的就是 io.geometry.crop_* 与 film_render.overscan.* 的实际数值。
        // 这里用 showLog 作 key，每次打开面板都重新问一次引擎，不吃旧值。
        val liveParams = remember(showLog, eng, session) {
            if (eng == null || session == 0L) ""
            else runCatching { eng.getParams(session) }.getOrNull()?.let { json ->
                val re = Regex("\"((?:io\\.geometry|film_render\\.overscan|io\\.preview)[^\"]*)\"\\s*:\\s*(\"[^\"]*\"|[^,}]+)")
                re.findAll(json).joinToString("\n") { "${it.groupValues[1]} = ${it.groupValues[2].trim()}" }
            } ?: ""
        }
        val text = remember(eng, liveParams) {
            buildString {
                // 顺序按"被截断时保住什么"排：用户复制出去的日志常常只有前 7000 字
                // （聊天窗口/文档转换会切），而参数 Schema 单独就有上万字。以前它排在
                // 运行日志前面，结果版本号、导出记录一条都传不回来 —— r64 那次就是
                // 这样，只能看到引擎能力和一份字段表。Schema 挪到最后，切掉也无所谓。
                append("==== 引擎能力 ====\n").append(eng?.capabilities ?: "(未创建)").append("\n\n")
                // 空不代表出错：没导入照片（session=0）时本来就没有"当前值"。
                // 写清楚原因，免得拿到日志的人把这一行当成渲染异常。
                append("==== 当前片边/几何 ====\n")
                    .append(liveParams.ifEmpty { "（未打开照片：先导入一张图再看这一段）" }).append("\n\n")
                append("==== 运行日志 ====\n").append(Diagnostics.dump()).append("\n\n")
                append("==== 参数 Schema ====\n").append(eng?.paramsSchema ?: "")
            }
        }
        // [r112] 诊断日志也走 DvSheet：它原来是一个 18sp 标题 + Material 按钮的居中弹窗，
        // 而正文是等宽日志 —— 一张表里两种排版。现在表头统一、正文 10.5sp 等宽、
        // "复制全文"是主按钮。
        DvSheet("诊断日志", meta = "${text.length} 字", liquid = navSrc,
            onDismiss = { showLog = false }) {
            Text(text, color = Dv.label2, fontSize = 11.sp,
                fontFamily = Dv.mono, lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = 18.dp)
                    .verticalScroll(rememberScrollState()).heightIn(max = 420.dp))
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DvGhostButton("关闭") { showLog = false }
                Spacer(Modifier.weight(1f))
                DvPrimaryButton("复制全文") {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("spektra_log", text))
                    showLog = false
                    status = "诊断日志已复制，请粘贴发给开发者"
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
    // 片边取景页：门幅固定，画面可拖动/缩放。只在有照片、且开了片边时出现
    if (showOsFrame) {
        val osBmp = photoBmp
        if (osBmp != null) {
            OverscanFrameEditor(
                src = osBmp.asImageBitmap(),
                format = overscanFormat,
                cx0 = osCropCx, cy0 = osCropCy, zoom0 = osZoom,
                stockLabel = FILM_VARIANTS.firstOrNull { it.id == filmVariant }?.label ?: "",
                onFormat = { f -> overscanFormat = f },
                onCancel = { showOsFrame = false },
                onConfirm = { x, y, z ->
                    osCropCx = x; osCropCy = y; osZoom = z
                    showOsFrame = false
                    renderTick++
                }
            )
        }
    }
    if (showBatch) BatchSheet(
        uris = batchUris,
        states = batchStates,
        running = batchRunning,
        onPick = {
            batchPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        onStart = { runBatch() },
        onStop = { batchStop = true },
        onClose = { if (!batchRunning) { showBatch = false; batchStop = false } },
    )

    // [r50] 已导出胶片 + live 工作室。都是铺满的普通 Composable（不是 Dialog）：
    // 侧滑返回才能逐级退（live → 列表 → 编辑器），而不是直接退回桌面。
    // [r100] 五层全屏页面走同一条过渡（`PageOverlay`：轻推 + 淡入）。以前是
    // `if (flag) Page(...)`，开是"啪"地盖上、关是"啪"地消失 —— 整个应用里
    // 动作幅度最大的几处，偏偏是唯一没有动画的几处。
    // [r171.9.98] 开源组件实验室：与主界面同一套 DvSheet / 暖光材质，不改动原有布局。
    PageOverlay(showOssLab) {
        DvSheet("开源组件", meta = "OSS LAB", opaque = true, onDismiss = { showOssLab = false }) {
            OssLabContent(
                st = ossState,
                onState = ::onOssChange,
                onJumpToFoto = {
                    showOssLab = false
                    EngineChoice.set(ctx, EngineKind.FOTU)
                    fotuJumpLens++
                },
                onApplyPaper = ::applyOssPaper,
                status = { status = it },
                fotuCfg = fotuCfg,
                onFotuCfg = { fotuCfg = it },
                libraryRev = ossLibRev,
                onLibraryChange = ::onOssLibraryChange,
                onDepthBokehRefresh = ::onDepthBokehRefresh,
            )
        }
    }

    PageOverlay(showExports) {
        ExportedFilmsPage(
            onClose = { showExports = false },
            onOpenLive = { rec, st -> livePair = rec to st },
            refreshKey = exportsTick,
        )
    }
    PageOverlay(livePair != null) {
        livePair?.let { (rec, st) ->
            LiveStudioPage(rec, st, onBack = { livePair = null })
        }
    }

    // [r68] 机内相机。拍完的照片在"卷"里，冲洗时按**那一卷的胶片**交给主界面 ——
    // 相机这一层不需要知道任何关于引擎的事，它只负责把底片和冲洗参数递出去。
    PageOverlay(showCamera) {
        CameraScreen(
        engine = engine,
        film = filmVariant,
        print = printVariant,
        onDevelop = { uris, filmOfRoll, printOfRoll ->
            // 卷上写的是哪支胶片，就把界面切到哪支：导进来之后 engine 收到的
            // film_stock 与这批底片的拍摄条件必须对得上，否则"按卷冲洗"是句空话。
            filmVariant = filmOfRoll
            printVariant = printOfRoll
            showCamera = false
            if (uris.size <= 1) {
                pendingImport.value = uris.firstOrNull()
            } else {
                // 多张：走已经成熟的批量冲洗（同一套设置逐张重冲再写出）
                batchUris = uris
                batchStates = uris.map { "等待" }
                showBatch = true
            }
        },
            onClose = { showCamera = false; renderTick++ },
        )
    }

    PageOverlay(showGallery) {
        GalleryPage(
            onClose = { showGallery = false },
            onOpenLightTable = { list -> lightTablePhotos = list; showGallery = false }
        )
    }
    PageOverlay(lightTablePhotos != null) {
        lightTablePhotos?.let { list ->
            LightTablePage(list, onClose = { lightTablePhotos = null; showGallery = true })
        }
    }

    // r148.4：退出时**先抢渲染闸门**再销毁引擎。
    //
    // 原来这里是裸调 `destroy()`：渲染/导出/批量冲洗跑在裸 Thread 或
    // NonCancellable 协程上，Activity 一 finish 它们可能还停在 native 里，VkDevice
    // 被主线程释放之后它们下一次进 nativeRender 就是 use-after-free。
    // 抢不到闸门 = 确实还有调用卡在里面，这时候宁可把这块显存漏给进程（马上要退，
    // 系统会回收），也不要在退出那一瞬间崩一次。
    DisposableEffect(Unit) {
        onDispose {
            val e = engine ?: return@onDispose
            val s = session
            val gate = renderGate
            val got = runCatching {
                gate.tryLock(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
            }.getOrDefault(false)
            if (!got) {
                Diagnostics.log("dispose", "闸门 1.5s 没抢到，跳过引擎销毁（避免在飞线程 use-after-free）")
                return@onDispose
            }
            try {
                if (s != 0L) runCatching { e.sessionRelease(s) }
                runCatching { e.destroy() }
            } finally {
                runCatching { gate.unlock() }
            }
        }
    }
}

fun labelOf(variantId: String): String =
    (FILM_GROUPS + PRINT_GROUPS).firstOrNull { g -> g.variants.any { it.id == variantId } }?.variants?.firstOrNull { it.id == variantId }?.label ?: variantId

/**
 * 参数条用的短名（r109）。
 *
 * 头部那一行只有 180dp 出头，`Kodak Portra Endura` 会把三个读数顶到导出按钮上。
 * 片名已经完整写在上面一行了，这里只需要一个"能分辨是哪种纸"的词，所以取
 * 最后一个词（Endura / Premier / Archive）。名字不是空格分隔的（中文型号）时
 * 退回前 8 个字 —— 截断总比溢出好，溢出会把按钮盖住。
 */
internal fun shortLabelOf(variantId: String): String {
    val full = labelOf(variantId)
    val last = full.substringAfterLast(' ')
    return if (last.length in 2..12) last else full.take(8)
}

// 片边格式显示名 -> 引擎 kFormats 键
internal fun osFormatKey(label: String): String = when (label) {
    "135 Half" -> "135_half"
    "135 宽幅" -> "135_xpan"
    "135 全宽" -> "135_full"
    "110 13×17" -> "110"
    "APS 16.7×30" -> "aps"
    "120 6×4.5" -> "120_645"
    "120 6×6" -> "120_6x6"
    "120 6×7" -> "120_6x7"
    "120 6×8" -> "120_6x8"
    "120 6×9" -> "120_6x9"
    "120 6×12" -> "120_6x12"
    "120 6×17" -> "120_6x17"
    // [r96] 电影摄影机的负片。标签不用中英混排，是因为这几支在暗房里本来就是
    // 按画幅代号叫的（Super 8 / Super 16 / 4P / 5P / 15P），中文译名反而没人用。
    "Super 8" -> "8_super"
    "Super 16" -> "16_super"
    "35mm 4P" -> "35_4perf"
    "65mm 5P" -> "65_5perf"
    "65mm 15P" -> "65_15perf"
    else -> label.lowercase()
}

// 片边门幅的长/短比（与 overscan_port.cpp 的 kFormats 实测 gate 尺寸一致，非臆想）
internal fun osGateRatio(format: String): Double = when (format) {
    "135_half" -> 24.0 / 18.0          // gate 24×18（portrait 半幅）
    "135_full" -> 69.5 / 35.0          // 全宽曝光：门就是整条片宽
    "110" -> 17.0 / 13.0               // gate 17×13
    "aps" -> 30.2 / 16.7               // gate 30.2×16.7
    "135_half_pair" -> 37.0 / 24.0     // 半格组：两格 18 + 1 mm 间隔
    "120_645" -> 56.0 / 41.5           // gate 56×41.5（Mamiya）
    "120_6x6" -> 1.0                   // 方幅 56×56
    "120_6x7" -> 69.5 / 56.0           // gate 69.5×56
    "120_6x8" -> 76.0 / 56.0
    "120_6x9" -> 84.0 / 56.0
    "135_xpan" -> 65.0 / 24.0
    "120_6x12" -> 112.0 / 56.0
    "120_6x17" -> 168.0 / 56.0
    // [r96] 电影画幅：门幅取 API-SPEC §24 的实测值（SMPTE 149 / 109 / BH-1866 / 145）
    "8_super" -> 5.79 / 4.01           // SMPTE 149，4:3
    "16_super" -> 12.35 / 7.50         // Super 16 type W，约 16:9
    "35_4perf" -> 24.89 / 18.67        // 全格（silent / Super 35），4:3
    "65_5perf" -> 52.63 / 23.01        // 2.07×0.91 in，约 2.29:1
    "65_15perf" -> 70.41 / 52.63       // 15 孔，片横着走
    else -> 36.25 / 24.3               // "135"：实测 36.25×24.3，3:2
}

// 开启片边时按当前照片比例自动选最接近的 gate 格式，让照片几乎不被裁切（片边仍引擎真实）
private fun osBestFormat(w: Int, h: Int): String {
    if (w <= 0 || h <= 0) return "135"
    val r = maxOf(w, h).toDouble() / minOf(w, h).toDouble()
    return listOf(
        "135" to 36.25 / 24.3, "135_half" to 24.0 / 18.0, "135_full" to 69.5 / 35.0,
        "120_645" to 56.0 / 41.5,
        "120_6x6" to 1.0, "120_6x7" to 69.5 / 56.0, "120_6x8" to 76.0 / 56.0,
        "120_6x9" to 84.0 / 56.0, "135_xpan" to 65.0 / 24.0, "120_6x12" to 112.0 / 56.0,
        "120_6x17" to 168.0 / 56.0, "110" to 17.0 / 13.0, "aps" to 30.2 / 16.7
    ).minBy { kotlin.math.abs(it.second - r) }.first
}

// ---------------------------------------------------------------------------
// 日期后背（RFC-031）的界面状态。
// 与片边一样属于"拍摄层"（SHOOT，非 live）：改一个值就要重冲一次负片。
// ---------------------------------------------------------------------------
data class DateBackCfg(
    val active: Boolean = false,
    // lcd 七段液晶（斜体）| dseg 数码管（直角、粗段，MF-28 那种）| dots 点阵 | data 拍摄数据
    val style: String = "lcd",
    val placement: String = "frame",  // frame 画面内四角 | rebate 齿孔间(135)/片边(120)
    val corner: String = "br",        // br 右下 | bl 左下 | tr 右上 | tl 左上
    val size: Float = 1f,             // 0.4…3，相对基准字号
    val ev: Float = 3.5f,             // −2…8，印字的曝光量（浓淡）
    val fmt: String = "yy_mm_dd",     // 日期/时间格式，见 dateBackText
    val tracking: Float = 1f,         // 字间距倍率，1 = 该字面原本的间距
)

/** 日期后背可选的格式。顺序就是界面上从左到右的顺序。 */
internal val DATE_BACK_FORMATS = listOf(
    "yy_mm_dd", "mm_dd_yy", "dd_mm_yy", "yyyy_mm_dd", "yy_mm_dd_hm", "dd_hhmm", "hh_mm_ss",
)

internal fun dateBackFormatLabel(fmt: String): String = when (fmt) {
    "yy_mm_dd" -> "年 月 日"
    "mm_dd_yy" -> "月 日 年"
    "dd_mm_yy" -> "日 月 年"
    "yyyy_mm_dd" -> "四位年"
    "yy_mm_dd_hm" -> "年月日 时分"
    "dd_hhmm" -> "日 时分"
    "hh_mm_ss" -> "时分秒"
    else -> fmt
}

/**
 * 按 [fmt] 排好一行日期/时间，交给引擎。
 *
 * 引擎只画字形，不认日历（`DateImprintParams::text` 就是"已经排好的一串"），
 * 所以格式全在宿主这一侧。沿用开源默认的日式写法：两位年份带撇号、月日不补零。
 * 时间用照片的拍摄时刻（没有 EXIF 时是现在）。
 *
 * 分隔符只用空格和冒号 —— 七段/点阵字面只认得数字、空格、撇号、冒号，
 * 别的字符会被当成一格空白跳过。
 */
internal fun dateBackText(fmt: String, year: Int, month: Int, day: Int, hh: Int, mi: Int, ss: Int): String {
    fun p2(v: Int) = "%02d".format(v)
    val yy = p2(year % 100)
    return when (fmt) {
        "mm_dd_yy" -> "$month $day '$yy"
        "dd_mm_yy" -> "$day $month '$yy"
        "yyyy_mm_dd" -> "$year $month $day"
        "yy_mm_dd_hm" -> "'$yy $month $day ${p2(hh)}:${p2(mi)}"
        "dd_hhmm" -> "$day ${p2(hh)}:${p2(mi)}"
        "hh_mm_ss" -> "${p2(hh)}:${p2(mi)}:${p2(ss)}"
        else -> "'$yy $month $day"
    }
}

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
    // 对比度蒙版（r33）：全部是 PRINT 层，改只重印相纸。默认全是引擎默认值
    // （active=false、两个档数=0、core=1.0、scale=0.03），不动它时出片完全不变。
    val cmActive: Boolean = false,
    val cmHighlights: Float = 0f,    // contrast_mask_highlights 0…3 档
    val cmShadows: Float = 0f,       // contrast_mask_shadows 0…3 档
    val cmCore: Float = 1f,          // contrast_mask_core 0…3 档
    val cmScale: Float = 0.03f,      // contrast_mask_scale 0.002…0.12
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

/** [r96] 电影负片画幅：片基上没有厂标边码，也不属于 135/120 两套印刷版式。 */
internal fun isCineFormat(format: String): Boolean =
    format == "8_super" || format == "16_super" || format == "35_4perf" ||
        format == "65_5perf" || format == "65_15perf"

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
    "kodak_portra_160nc" to ("KODAK PORTRA 160NC" to "KODAK PORTRA 160NC"),
    "kodak_portra_160vc" to ("KODAK PORTRA 160VC" to "KODAK PORTRA 160VC"),
    "kodak_portra_400nc" to ("KODAK PORTRA 400NC" to "KODAK PORTRA 400NC"),
    "kodak_portra_400vc" to ("KODAK PORTRA 400VC" to "KODAK PORTRA 400VC"),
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
// ───────────────────────────── 原色 / 校色 ─────────────────────────────
//
// 引擎对每支胶片都有一套「中性滤片」（engine/resources/neutral_print_filters.json：
// 按 相纸 → 光源 → 胶片 给出 c/m/y 三支滤片的补偿量），印相前由 digest() 装进
// enlarger.*_filter_neutral。它的作用是把每支片的负片都**配平到中性** —— 这是彩扩机
// 的做法，物理上没错，但它同时也是"26 支胶片印出来一模一样"的根因：
// Portra 400 用 M52/Y53、Fuji C200 用 M70/Y84、Vision3 500T 用 M29/Y35，各自被自己的
// 滤片拉回同一个点，最后就只剩一点点曲线差异。
//
// 「原色」= 不再各配各的，所有胶片共用同一套滤片（这张表里的均值），于是每支片自己
// 的色偏就按「自己的滤片 − 共用滤片」显出来。注意这不是随便加的滤镜：数值全部来自
// 上面那个 JSON，只是把"配平"这一步关掉。
//
// 为什么不能直接改 c/m/y 三个中性滤片：换胶片时 set_params 会 init_params + digest()，
// digest() 一定会用数据库把 c/m/y 改写回这支片自己的值（engine.cpp:1790）。所以这里
// 走的是 m/y_filter_shift —— 它是"在自身中性滤片之上再加多少 CC"的增量，digest 不碰，
// 印相时直接参与光谱计算（printing.cpp:100），并且是 live 字段（切换只重印，不重冲）。
//
// 一个 shift 单位 = FILTER_CC_SCALE CC。引擎默认 1，即滑杆推到头也只有 1 CC，等于没
// 接线；60 与真实放大机的滤片量程一致。
private const val FILTER_CC_SCALE = 60f

/** 胶片 id → 相对共用滤片的偏移（品红 CC，黄 CC）。数据取自 neutral_print_filters.json
 *  的 kodak_portra_endura / TH-KG3 一栏（各相纸之间同一支片的偏移差在 ±5 CC 以内，
 *  取一张相纸的量足够代表方向与幅度）。正数 = 比共用的更"黄/品红"。 */
private val FILM_CAST_CC: Map<String, FloatArray> = mapOf(
    "kodak_portra_400" to floatArrayOf(+1.9f, +1.7f),
    "kodak_portra_160" to floatArrayOf(-6.5f, +1.0f),
    // r92：NC / VC 四条支线。数值同样是「均值 − 这支片」（neutral_print_filters.json
    // 的 Portra Endura / TH-KG3 一栏），符号与上面一致：正数 = 比共用滤片更黄/更品红。
    // VC 的品红补偿普遍比 NC 小 2~4 CC —— 它在片基上本来就偏鲜艳，配平时拉得少。
    "kodak_portra_160nc" to floatArrayOf(+0.5f, +16.1f),
    "kodak_portra_160vc" to floatArrayOf(+2.4f, +18.8f),
    "kodak_portra_400nc" to floatArrayOf(+1.5f, +17.3f),
    "kodak_portra_400vc" to floatArrayOf(+5.8f, +19.3f),
    "kodak_portra_800" to floatArrayOf(-12.4f, -11.8f),
    "kodak_portra_800_push1" to floatArrayOf(-12.6f, -13.8f),
    "kodak_portra_800_push2" to floatArrayOf(-12.8f, -15.3f),
    "kodak_gold_200" to floatArrayOf(-5.2f, -1.3f),
    "kodak_ektar_100" to floatArrayOf(-20.9f, -6.5f),
    "kodak_ultramax_400" to floatArrayOf(-5.2f, -4.9f),
    "kodak_verita_200d" to floatArrayOf(-9.8f, -12.9f),
    "kodak_vision3_50d" to floatArrayOf(+17.7f, +17.1f),
    "kodak_vision3_200t" to floatArrayOf(+23.6f, +21.0f),
    "kodak_vision3_250d" to floatArrayOf(+17.6f, +20.9f),
    "kodak_vision3_500t" to floatArrayOf(+24.2f, +18.9f),
    "fujifilm_pro_400h" to floatArrayOf(+20.0f, +29.6f),
    "fujifilm_xtra_400" to floatArrayOf(-17.5f, -31.2f),
    "fujifilm_c200" to floatArrayOf(-16.2f, -29.6f),
    // 反转片在表里本来统一是 50/50，与均值只差 3~4 CC —— 几乎看不出，但保持数据一致
    "kodak_ektachrome_100" to floatArrayOf(+3.5f, +4.3f),
    "kodak_kodachrome_64" to floatArrayOf(+3.5f, +4.3f),
    "fujifilm_velvia_100" to floatArrayOf(+3.5f, +4.3f),
    "fujifilm_provia_100f" to floatArrayOf(+3.5f, +4.3f),
    // 黑白片不在那张表里（digest 保留引擎默认 65/55），偏移就是"共用 − 默认"
    "fujifilm_neopan_acros_100_ii" to floatArrayOf(-11.5f, -0.7f),
    "ilford_hp5_plus_400" to floatArrayOf(-11.5f, -0.7f),
    "kodak_tmax_100" to floatArrayOf(-11.5f, -0.7f),
    "kodak_tri_x_400" to floatArrayOf(-11.5f, -0.7f),
    "cinestill_50d" to floatArrayOf(+17.7f, +17.1f),   // 与 Vision3 50D 同乳剂
    "cinestill_800t" to floatArrayOf(+24.2f, +18.9f),  // 与 Vision3 500T 同乳剂
)

private fun filmCastCc(filmId: String): FloatArray? = FILM_CAST_CC[filmId]

/**
 * 拼出「滤片刻度 + 两支滤片位移」这一段 delta（不含前后逗号）。
 * 校色模式（trueColor=false）时偏移为 0，只把用户自己的位移按 CC 刻度发下去。
 */
private fun filterShiftDelta(filmId: String, trueColor: Boolean,
                             userM: Float, userY: Float): String {
    val c = if (trueColor) filmCastCc(filmId) else null
    val m = (userM + (c?.get(0) ?: 0f) / FILTER_CC_SCALE).coerceIn(-0.999f, 0.999f)
    val y = (userY + (c?.get(1) ?: 0f) / FILTER_CC_SCALE).coerceIn(-0.999f, 0.999f)
    return "\"filter_shift_scale\":$FILTER_CC_SCALE,\"y_filter_shift\":$y,\"m_filter_shift\":$m"
}

// [r11·第0批] PRINT 层的参数字段（对应 params.cpp 里 LAYER == PRINT 的那些）。
// 只改这些时负片完全不变，可以用 spk_reprint 跳过重冲。
private val PRINT_LAYER_KEYS = setOf(
    "print_stock", "print_exposure", "m_filter_shift", "y_filter_shift",
    "c_filter_neutral", "m_filter_neutral", "y_filter_neutral",
    "preflash_exposure", "enlarger_illuminant", "glare_active", "glare_amount",
    "scanner_white_correction", "scanner_black_correction", "scanner_lens_blur",
    "output_color_space", "output_cctf_encoding", "extended_dynamic_range",
    "filter_shift_scale", "preview_long_edge",
    // [r33] 对比度蒙版全在 PRINT 层（params.cpp:108-116 标的就是 PRINT）：
    // 它只改变印相曝光，负片一个像素都不变。漏掉这几个键的话，拖一下蒙版滑杆
    // 会走完整渲染（重冲负片），白白多等一两秒。
    "contrast_mask_active", "contrast_mask_highlights", "contrast_mask_shadows",
    "contrast_mask_core", "contrast_mask_scale",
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
private fun computeCrop(w: Double, h: Double, ratioIdx: Int, rotDeg: Double,
                        quarterTurns: Int = 0,
                        cameraCrop: HasselbladCrop.Rect? = null): DoubleArray {
    // r169：3FR 机内裁切是**绝对矩形**，不是居中比例 —— 直接采用，
    // 不再按 cropRatioIdx / 拉直 / 转向算（那些操作会由调用方清掉 cameraCrop）。
    if (cameraCrop != null) {
        return doubleArrayOf(
            cameraCrop.x.coerceIn(0.0, 1.0), cameraCrop.y.coerceIn(0.0, 1.0),
            cameraCrop.w.coerceIn(0.01, 1.0), cameraCrop.h.coerceIn(0.01, 1.0))
    }
    var cw = 1.0
    var ch = 1.0
    val ratio = CROP_RATIOS.getOrNull(ratioIdx)?.second ?: 0.0
    // [r112] 90° 转向。
    //
    // 引擎的顺序是"先按 quarter_turns 转、再按 crop 裁"，而这里一直拿**源图**的 w/h
    // 去比目标比例。转过 90° 之后宽高互换，于是选 16:9 实际裁出的是 9:16 —— 竖图选
    // 宽幅，得到一张比原图还窄的条。这里先把尺寸换到"转完以后的显示空间"里算，
    // 再把结果映射回源图的两个比例（显示宽对应源高、显示高对应源宽）。
    val odd = (((quarterTurns % 4) + 4) % 4) % 2 == 1
    val dispW = if (odd) h else w
    val dispH = if (odd) w else h
    if (ratio > 0.0 && dispW > 0.0 && dispH > 0.0) {
        val srcR = dispW / dispH
        var fw = 1.0
        var fh = 1.0
        if (srcR > ratio) fw = (ratio * dispH) / dispW      // 画面更宽 → 左右裁
        else fh = dispW / (ratio * dispH)                   // 画面更高 → 上下裁
        fw = fw.coerceIn(0.05, 1.0)
        fh = fh.coerceIn(0.05, 1.0)
        cw = if (odd) fh else fw
        ch = if (odd) fw else fh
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
 * FotoFilm 的源图：按档案帧的尺寸量级解码（JPEG/PNG），RAW 交给上层兜底。
 *
 * 用 inSampleSize 而不是解码完整张再缩 —— 一张 6000×4000 的 24 MP 位图是 96 MB，
 * 每拖一次滑杆都分配一份，GC 都追不上。
 */
private fun decodeFotuSource(ctx: Context, uri: Uri, maxEdge: Int = 4000): Bitmap? = runCatching {
    val b0 = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, b0) }
    if (b0.outWidth <= 0 || b0.outHeight <= 0) return@runCatching null
    var sample = 1
    while (maxOf(b0.outWidth, b0.outHeight) / (sample * 2) >= maxEdge) sample *= 2
    val o = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val raw = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        ?: return@runCatching null
    // BitmapFactory 不读 EXIF 方向：竖拍的照片（Orientation 6/8）会横躺着进来，
    // 再被 fitToFrame 按 4:3 裁一刀，观感就是"莫名其妙斜着的画面"。
    val deg = runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            when (ExifInterface(ins).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
    }.getOrDefault(0f)
    if (deg == 0f) raw else {
        val m = android.graphics.Matrix().apply { postRotate(deg) }
        Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { raw.recycle() }
    }
}.getOrNull()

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

// 拿 Uri 的真实文件名（photopicker 尾段只有数字），用于 RAW 扩展名检测
internal fun rawDisplayName(ctx: Context, uri: Uri): String {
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

// [r40.2] 片边把照片"变成成品"的两步倍率，必须在渲染**之前**算出来，否则
// 预算判定就是在猜：
//   kept —— 片边先按门幅比例裁一刀，源图里还剩多少面积（≤1，关片边时 1）；
//   area —— 画布 / 帧（≥1，多出来的是片边与齿孔）。
// 两个倍率都与 tier 尺寸无关，所以拿 live 的布局算 full 的账也是准的。
private data class OverscanRatios(val area: Double, val kept: Double)

/**
 * r40.5 一句话说清渲染池现在占了多少显存。
 *
 * `spk_memory_report` 里的 pool 段有 total/live/free/frame_high_water 四个数，
 * 导出失败时这四个数比"崩了"三个字有用得多：`live` 是这次渲染真正要的，
 * `free` 是池里白占的，`frame_high_water` 是这块芯片历史上同时活过多少。
 */
private fun poolSummary(eng: SpektraEngine): String {
    val s = runCatching { eng.memoryReport() }.getOrNull() ?: return "池 (读不到)"
    fun n(key: String): Long =
        Regex("\"$key\"\\s*:\\s*([0-9]+)").find(s)?.groupValues?.get(1)?.toLongOrNull() ?: -1L
    fun mib(v: Long) = if (v < 0) "?" else "${v / 1048576}"
    return "池 占用=${mib(n("live_bytes"))}MiB 空闲=${mib(n("free_bytes"))}MiB " +
        "峰值=${mib(n("frame_high_water_bytes"))}MiB"
}

/**
 * r40.6 标出 16 bit 帧里「从未被写入」的行。
 *
 * 判据是"整行三个通道都严格为 0"。16 bit 下真正的暗部几乎不可能整行恒 0
 * （胶片黑位也有 ±1 码的噪声），所以恒 0 只能是"这块显存没被 dispatch 写过"。
 * 这正是 Adreno 830 在大画布上的表现：dispatch 返回成功，行却没写。
 *
 * 单行只取 96 个等距采样点 —— 丢写是按整段行丢的，不会只丢一行里的一小截；
 * 全宽扫 24.6 MP 要过两亿次，导出本来就慢，没必要。
 */
private fun blankRowMask(f: Frame16): BooleanArray {
    val out = BooleanArray(f.h)
    val px = f.px
    val w = f.w
    if (w <= 0 || f.h <= 0) return out
    val w4 = w * 4
    val step = maxOf(1, w / 96)
    var y = 0
    while (y < f.h) {
        val base = y * w4
        var blank = true
        var x = 0
        while (x < w) {
            val o = base + x * 4
            if ((px[o].toInt() or px[o + 1].toInt() or px[o + 2].toInt()) != 0) { blank = false; break }
            x += step
        }
        out[y] = blank
        y++
    }
    return out
}

/**
 * r40.6 把 alt 里有内容、而 dst 里是空白的行整行搬过去。
 *
 * 两次渲染的缺口位置不重叠时，这一步就是「补全」。返回补了多少行。
 * 尺寸不同不能合并 —— 那种情况只能整帧替换（调用方自己判断）。
 */
private fun fillBlankRows(dst: Frame16, alt: Frame16, blank: BooleanArray,
                          altBlank: BooleanArray): Int {
    if (dst.w != alt.w || dst.h != alt.h) return 0
    val d = dst.px
    val a = alt.px
    val w4 = dst.w * 4
    var filled = 0
    var y = 0
    while (y < dst.h) {
        if (blank[y] && !altBlank[y]) {
            val o = y * w4
            System.arraycopy(a, o, d, o, w4)
            filled++
        }
        y++
    }
    return filled
}

/**
 * r40.6 最后剩下的几十行不值得为它降分辨率。
 *
 * 到这一步，缺口已经是零零星星的单行。整行是空的，上下邻行本来就在画面里
 * 连着，直接拿最近的非空行填掉 —— 一行像素在 4000 行里看不出来，但一条
 * 全黑的横带一眼就能看见。宁可补，不留缝。
 */
private fun fillFromNeighborRows(f: Frame16, blank: BooleanArray): Int {
    val w4 = f.w * 4
    val px = f.px
    var filled = 0
    var y = 0
    while (y < f.h) {
        if (blank[y]) {
            var up = y - 1
            while (up >= 0 && blank[up]) up--
            val src = if (up >= 0) up else {
                var dn = y + 1
                while (dn < f.h && blank[dn]) dn++
                if (dn < f.h) dn else -1
            }
            if (src >= 0) {
                System.arraycopy(px, src * w4, px, y * w4, w4)
                filled++
            }
        }
        y++
    }
    return filled
}

private fun overscanRatios(
    eng: SpektraEngine, session: Long, srcW: Int, srcH: Int, overscanOn: Boolean,
): OverscanRatios {
    if (!overscanOn) return OverscanRatios(1.0, 1.0)
    var area = 0.0
    var kept = 1.0
    runCatching {
        val s = eng.overscanLayout(session)
        fun num(key: String): Double =
            Regex("\"$key\"\\s*:\\s*([0-9.]+)").find(s)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val fw = num("frame_w"); val fh = num("frame_h")
        val cw = num("canvas_w"); val ch = num("canvas_h")
        if (fw > 0 && fh > 0 && cw > 0 && ch > 0) {
            area = (cw / fw) * (ch / fh)
            // 帧比源图更"瘦"就是被横着裁了一刀，剩下的面积按比例反过来算；
            // 反过来（帧更宽）说明裁的是上下，同理。两向取小即可。
            if (srcW > 0 && srcH > 0) {
                val frameAspect = fw / fh
                val srcAspect = srcW.toDouble() / srcH
                kept = minOf(1.0, frameAspect / srcAspect, srcAspect / frameAspect)
            }
        }
    }
    if (area <= 1.0001) area = GpuBudget.FALLBACK_OVERSCAN_AREA
    return OverscanRatios(area, kept)
}

// 导入时顺带生成的预览小图长边：缩略图源与「长按看原图」都用它。
// 45 MP 的全幅 float 是 440 MB，堆上不会再放这一份。
private const val IMPORT_PREVIEW_EDGE = 1600
/** FotoFilm 预览长边：与最终画布同尺寸，宿主一次出图，不再渲大后二次缩放。 */
private const val FOTU_PREVIEW_EDGE = 1400

private data class RawImport(
    val session: RawSession,
    val thumb: Triple<FloatArray, Int, Int>,
)

/**
 * [r40] RAW 导入：解码、裁遮罩边、按设备预算缩放，然后**直接在 native 侧开会话**。
 *
 * 旧路径把解码结果变成 Java float[] 再交给引擎，45 MP 时堆上要住 440 MB，
 * 于是解码只能砍半 —— 「导出不是全分辨率」的根因在导入这一端。现在像素
 * 全程留在 native 堆，工作分辨率只由设备的 SSBO 上限和内存决定。
 *
 * 返回的 thumb 是长边 ≤1600 的小图，只用于缩略图与原图对比。
 */
private fun importRaw(ctx: Context, uri: Uri, eng: SpektraEngine): RawImport? {
    val f = File(ctx.cacheDir, "import_raw_${System.currentTimeMillis()}.dng")
    try {
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            f.outputStream().use { input.copyTo(it) }
        } ?: return null

        // 先只读头：机型/解码器写日志，同时也让「这一档 ARW 到底走哪个解码器」
        // 在真机日志里可查（A7 V 的 Compressed 需要 sony_arw6_load_raw 补丁）。
        val probe = eng.rawProbe(f.absolutePath)
        val heapBytes = Runtime.getRuntime().maxMemory()
        val workPixels = GpuBudget.workPixels(eng, heapBytes)
        Diagnostics.log(
            "import",
            "RAW 头：${probe ?: "探测失败"}；设备预算 ${workPixels / 1_000_000} MP" +
                "（约 ${GpuBudget.estimateEdge(workPixels)} 长边 @3:2），" +
                "堆 ${heapBytes / 1048576} MiB（渲染可占 ${GpuBudget.heapBudgetPx(heapBytes) / 1_000_000} MP），" +
                "SSBO ${eng.maxStorageBufferRange / 1048576} MiB"
        )

        // r171.7：读 RAW 内嵌的镜头校正参数。Sony ARW 的畸变、DNG 的
        // WarpRectilinear/FixVignetteRadial。校正在引擎解码后、spk_open 前
        // 一次性做完，之后所有预览/冲洗/导出都拿到校正后的像素。
        // 注意：read() 会 use 掉输入流，兜底必须另开一次（同一个 Uri 可以重复 open）。
        val lensJson = try {
            val embedded = ctx.contentResolver.openInputStream(uri)?.use { LensProfile.read(it) }
            embedded ?: ctx.contentResolver.openInputStream(uri)?.use {
                LensProfile.fromDatabase(ctx, it, null, null)   // 兜底：EXIF 镜头名查 lensfun 库
            }
        } catch (t: Throwable) { null }
        val openJson = if (lensJson == null) "{\"preview_long_edge\":1280}"
                       else "{\"preview_long_edge\":1280,\"lens_profile\":$lensJson}"
        Diagnostics.log("import", when {
            lensJson == null -> "镜头校正：无内嵌参数且未匹配到镜头库，原样解码"
            lensJson.contains("\"centre\"") && !lensJson.contains("\"vignetting\"") -> "镜头校正：已应用（内嵌或镜头库），解码后一次校正"
            else -> "镜头校正：已应用，解码后一次校正"
        })

        // 小图缓冲按 1:1 上限分配，实际写回长度由 outSize 决定。
        val thumbBuf = FloatArray(IMPORT_PREVIEW_EDGE * IMPORT_PREVIEW_EDGE * 3)
        val session = eng.decodeRawOpen(
            f.absolutePath, workPixels, openJson, thumbBuf
        ) ?: return null
        if (session.thumbW <= 0 || session.thumbH <= 0) {
            Diagnostics.log("import", "小图生成失败（thumb=0），缩略图将退回工作源降采样")
        }
        return RawImport(session, Triple(thumbBuf, session.thumbW, session.thumbH))
    } finally {
        runCatching { f.delete() }
    }
}

private fun decodePhotoToFloat(
    ctx: Context, uri: Uri, engine: SpektraEngine? = null,
): Triple<FloatArray, Int, Int>? {
    val resolver = ctx.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    // [r171.9.19] 3000 是给 256 MB 堆留的余量（bmp + IntArray + FloatArray 三份
    // 同时在场，4096 长边约 251 MB）。512 MB 堆的机器没有必要吃这个亏：一张
    // 4096×3072 的 JPEG 进来被压到 3000，导出时再想「全尺寸」也拿不回来。
    // 按堆分档，小内存机保持原值。
    val maxEdge = if (Runtime.getRuntime().maxMemory() >= 384L * 1024 * 1024) 4096 else 3000
    // [r171.9.103] 批量冲洗 / 叠片 / 解码曲线重算这条栅格解码路径以前只看堆，
    // 不看 GPU 单块 SSBO 上限。Adreno 750（8 Gen 3）的 maxStorageBufferRange
    // 只有 128 MiB，4096×3072×3×4 = 151 MB 的源平面在 open 时分配得出来，
    // 但 renderFrame 的第一个 kernel `spk_cctf_decode` 绑整块平面就报
    // `buffer exceeds maxStorageBufferRange`，整批照片无一幸免。
    // 单张导入走的是 GpuBudget.workPixels，本来就已经按这条硬上限降过采样；
    // 这里把同一条硬上限补进公共解码器，两条路径口径一致。
    val gpuMaxPx = engine?.let { (GpuBudget.hardRangeBytes(it) / GpuBudget.BYTES_PER_PX).toLong() }
        ?: Long.MAX_VALUE
    val sampleEdge = minOf(maxEdge.toLong(), kotlin.math.sqrt(gpuMaxPx.toDouble()).toLong())
        .coerceAtLeast(640L).toInt()
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= sampleEdge) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    var bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
    // r148.4：旋转和缩放都会 new 出一张新位图。原来直接 `bmp = ...` 覆盖，上一张
    // 24–48 MB 的 ARGB_8888 只能等 GC —— 而这里经常连着调两次（导入一次、
    // 每条解码曲线松手再一次），低内存机型会直接 OOM，被上层吞成"应用失败"。
    val rotated = applyExifRotation(bmp, uri, ctx)
    if (rotated !== bmp) { runCatching { bmp.recycle() }; bmp = rotated }
    val pixelScale = kotlin.math.sqrt(
        gpuMaxPx.toDouble() / (bmp.width.toDouble() * bmp.height),
    ).toFloat()
    val scale = minOf(1f, maxEdge.toFloat() / maxOf(bmp.width, bmp.height), pixelScale)
    if (scale < 1f) {
        val nw = (bmp.width * scale).toInt().coerceAtLeast(1); val nh = (bmp.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bmp, nw, nh, true)
        if (scaled !== bmp) { runCatching { bmp.recycle() }; bmp = scaled }
    }
    val fw = bmp.width; val fh = bmp.height; val n = fw * fh
    val px = IntArray(n); bmp.getPixels(px, 0, fw, 0, 0, fw, fh)
    val f = FloatArray(n * 3); var i = 0
    for (p in px) { f[i++] = ((p shr 16) and 0xFF) / 255f; f[i++] = ((p shr 8) and 0xFF) / 255f; f[i++] = (p and 0xFF) / 255f }
    if (!bmp.isRecycled) bmp.recycle()
    return Triple(f, fw, fh)
}

/** 采样平均色（16×16 网格）：只用于日志里判"缩略图是不是真的被印上了、有没有跟着胶片变"。 */
/** 平均 HSV 饱和度（采样 16×16 点）。用来判断"缩略图之间到底是色偏不同，还是根本没上色"。 */
private fun avgSat(b: Bitmap): Float {
    val stepX = (b.width / 16).coerceAtLeast(1); val stepY = (b.height / 16).coerceAtLeast(1)
    var acc = 0f; var n = 0
    var y = 0
    while (y < b.height) {
        var x = 0
        while (x < b.width) {
            val c = b.getPixel(x, y)
            val r = ((c shr 16) and 0xFF) / 255f
            val g = ((c shr 8) and 0xFF) / 255f
            val bl = (c and 0xFF) / 255f
            val mx = maxOf(r, g, bl); val mn = minOf(r, g, bl)
            if (mx > 0.004f) acc += (mx - mn) / mx
            n++
            x += stepX
        }
        y += stepY
    }
    return if (n == 0) 0f else acc / n
}

/** 平均色相 / 饱和 / 亮度（64×64 采样）。色相按饱和度加权做圆周平均 —— 直接算术平均会在
 *  0°/360° 处把红紫拉成青绿。只用于日志里判断"冲洗有没有把某种颜色推走"。 */
private class HsvStat(val h: Float, val s: Float, val v: Float,
                       val greenShare: Float = 0f, val greenHue: Float = 0f,
                       val coherence: Float = 0f)

/**
 * 把"原图 vs 成片"的色相并排写进诊断日志。
 *
 * 一问一答：用户说"绿叶冲洗后变黄绿"，到底是引擎把绿推走了（Δ 大），还是负片本身就该这样
 * （Δ 在 10° 量级）？两行就够判断 —— 一行整体（会被大面积黄褐/天空稀释），一行只取绿带
 * （75°–165° 且饱和度 ≥0.12）的占比与平均色相，那一行才是"叶子"本身。
 *
 * 注意：色相必须按**饱和度加权做圆周平均**。直接算术平均会在 0°/360° 处把红紫拉成青绿，
 * 而且大面积灰（s≈0，色相无意义）会把结果拖向随便哪个方向。
 */
private fun logColourPair(tag: String, inH: HsvStat, outH: HsvStat) {
    val weak = minOf(inH.coherence, outH.coherence) < 0.25f
    Diagnostics.log("colour",
        ("$tag 整体 原图 %.1f°/s%.3f/v%.2f → 成片 %.1f°/s%.3f/v%.2f | Δ色相 %+.1f° " +
            "| 集中 R=%.2f/%.2f" + if (weak) " 分布分散，Δ 不可信" else "")
            .format(inH.h, inH.s, inH.v, outH.h, outH.s, outH.v, hueDelta(inH.h, outH.h),
                inH.coherence, outH.coherence))
    if (inH.greenShare > 0.02f && outH.greenShare > 0.02f) {
        Diagnostics.log("colour",
            ("$tag 绿带(75–165°) 占比 %.0f%%→%.0f%% 色相 %.1f°→%.1f° | Δ色相 %+.1f°")
                .format(inH.greenShare * 100f, outH.greenShare * 100f,
                    inH.greenHue, outH.greenHue, hueDelta(inH.greenHue, outH.greenHue)))
    } else if (inH.greenShare > 0.02f || outH.greenShare > 0.02f) {
        // 一边有绿一边没有（比如整片被推到黄），色相就没意义了，只报占比
        Diagnostics.log("colour",
            ("$tag 绿带(75–165°) 占比 %.0f%%→%.0f%% —— 有一侧不足 2%%，Δ 不作数")
                .format(inH.greenShare * 100f, outH.greenShare * 100f))
    }
}

private fun avgHueSat(b: Bitmap): HsvStat {
    val stepX = (b.width / 64).coerceAtLeast(1); val stepY = (b.height / 64).coerceAtLeast(1)
    var hx = 0.0; var hy = 0.0; var wsum = 0.0; var sSum = 0.0; var vSum = 0.0; var n = 0
    // 绿带（75°–165°）单独统计：一张图里叶子往往只占一小块，混进全图平均就被黄褐、天空稀释掉了
    var gx = 0.0; var gy = 0.0; var gw = 0.0; var gn = 0
    var y = 0
    while (y < b.height) {
        var x = 0
        while (x < b.width) {
            val c = b.getPixel(x, y)
            val r = ((c shr 16) and 0xFF) / 255f
            val g = ((c shr 8) and 0xFF) / 255f
            val bl = (c and 0xFF) / 255f
            val mx = maxOf(r, g, bl); val mn = minOf(r, g, bl)
            val d = mx - mn
            val s = if (mx > 1e-6f) d / mx else 0f
            var h = when {
                d < 1e-6f -> 0f
                mx == r -> 60f * (((g - bl) / d) % 6f)
                mx == g -> 60f * (((bl - r) / d) + 2f)
                else -> 60f * (((r - g) / d) + 4f)
            }
            if (h < 0f) h += 360f       // max==r 且 g<bl 时 %6 会给负值，别让它污染圆周平均
            val rad = Math.toRadians(h.toDouble())
            hx += Math.cos(rad) * s; hy += Math.sin(rad) * s; wsum += s
            if (s >= 0.12f && h >= 75f && h <= 165f) {
                gx += Math.cos(rad) * s; gy += Math.sin(rad) * s; gw += s; gn++
            }
            sSum += s; vSum += mx; n++
            x += stepX
        }
        y += stepY
    }
    if (n == 0) return HsvStat(0f, 0f, 0f)
    var h = if (wsum > 1e-9) Math.toDegrees(Math.atan2(hy, hx)).toFloat() else 0f
    if (h < 0f) h += 360f
    var gh = if (gw > 1e-9) Math.toDegrees(Math.atan2(gy, gx)).toFloat() else 0f
    if (gh < 0f) gh += 360f
    // [r27] 圆周平均的"合力长度" R=|Σ s·e^{i·h}| / Σs。
    // R→1 表示全图色相集中（Δ 有意义）；R→0 表示橙/蓝两团势均力敌，
    // 这时合成向量几乎为零，平均色相会随一点点权重变化整个翻到对面 ——
    // 真机日志里那行 "32.1° → 206.8° Δ+174.7°" 就是这么来的，不是画面反色。
    val coh = if (wsum > 1e-9) (Math.sqrt(hx * hx + hy * hy) / wsum).toFloat() else 0f
    return HsvStat(h, (sSum / n).toFloat(), (vSum / n).toFloat(),
        gn.toFloat() / n, gh, coh)
}

/** 两个色相之间的最短夹角（−180°…+180°）。 */
private fun hueDelta(a: Float, b: Float): Float {
    var d = b - a
    while (d > 180f) d -= 360f
    while (d < -180f) d += 360f
    return d
}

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

// [r25] 长按「原图」用的位图。
//
// **两种输入不能同样对待**（这正是 RAW 长按一片死黑的原因）：
//   · 普通照片：decodePhotoToFloat 直接把 8bit sRGB 值 /255 存进 float，
//     已经是**显示编码值**，×255 就是屏上该有的样子。
//   · RAW：LibRaw 解码出来的是**线性 ProPhoto**（raw_headroom.cpp 明确
//     "omit both that stage and its output curve"，即没有 gamma），数值大多
//     落在 0.05~0.2。直接 ×255 得到 13~51 —— 看得出轮廓，但整体死黑。
//     必须补上「ProPhoto→sRGB 矩阵 + sRGB 编码曲线」这两步，才是能看的原图。
//
// 引擎自己那条路不用管：MainActivity 已经在 delta 里按 photoIsRaw 分别下发
// input_color_space=sRGB/ProPhoto 与 input_cctf_decoding，成片一直是对的。
// 错的只有这块旁路出来的预览位图。
private fun makeThumb(f: FloatArray, w: Int, h: Int, edge: Int, linearProPhoto: Boolean = false): Bitmap {
    val scale = edge.toFloat() / maxOf(w, h)
    val nw = (w * scale).toInt().coerceAtLeast(1); val nh = (h * scale).toInt().coerceAtLeast(1)
    val bmp = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
    val px = IntArray(nw * nh); var k = 0
    for (y in 0 until nh) for (x in 0 until nw) {
        val sx = (x / scale).toInt().coerceIn(0, w - 1); val sy = (y / scale).toInt().coerceIn(0, h - 1)
        val o = (sy * w + sx) * 3
        px[k++] = if (linearProPhoto) proPhotoToSrgbPacked(f[o], f[o + 1], f[o + 2])
        else {
            val r = (f[o] * 255).toInt().coerceIn(0, 255); val g = (f[o + 1] * 255).toInt().coerceIn(0, 255); val b = (f[o + 2] * 255).toInt().coerceIn(0, 255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    bmp.setPixels(px, 0, nw, 0, 0, nw, nh)
    return bmp
}

/** 线性 ProPhoto(D50) → sRGB 编码值，返回 0xFFRRGGBB。矩阵取自 ICC / sRGB 规范。 */
private fun proPhotoToSrgbPacked(r0: Float, g0: Float, b0: Float): Int {
    // ProPhoto RGB → XYZ(D50)
    val x = 0.7976749f * r0 + 0.1351917f * g0 + 0.0313534f * b0
    val y = 0.2880402f * r0 + 0.7118741f * g0 + 0.0000857f * b0
    val z = 0.0000000f * r0 + 0.0000000f * g0 + 0.8252100f * b0
    // Bradford 适应：D50 → D65（sRGB 的白点）
    val x2 = 0.9555766f * x - 0.0230393f * y + 0.0631636f * z
    val y2 = -0.0282895f * x + 1.0099416f * y + 0.0210077f * z
    val z2 = 0.0122982f * x - 0.0204830f * y + 1.3299098f * z
    // XYZ(D65) → 线性 sRGB，再按 sRGB 曲线编码
    val lr = 3.2404542f * x2 - 1.5371385f * y2 - 0.4985314f * z2
    val lg = -0.9692660f * x2 + 1.8760108f * y2 + 0.0415560f * z2
    val lb = 0.0556434f * x2 - 0.2040259f * y2 + 1.0572252f * z2
    val r = (srgbEncode(lr) * 255f + 0.5f).toInt().coerceIn(0, 255)
    val g = (srgbEncode(lg) * 255f + 0.5f).toInt().coerceIn(0, 255)
    val b = (srgbEncode(lb) * 255f + 0.5f).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

/** sRGB 传输函数（线性 → 编码）。负值和大过 1 的 headroom 都先夹住。 */
private fun srgbEncode(v0: Float): Float {
    val v = v0.coerceIn(0f, 1f)
    return if (v <= 0.0031308f) v * 12.92f else 1.055f * Math.pow(v.toDouble(), 1.0 / 2.4).toFloat() - 0.055f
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

/** `file://` 的同一帧兄弟文件（f_1.dng → f_1.jpg）；content:// 一律返回 null。 */
private fun Uri.fileSibling(ext: String): Uri? = runCatching {
    if (scheme != "file") return null
    val p = path ?: return null
    val base = p.substringBeforeLast('.', p)
    val f = java.io.File("$base.$ext")
    if (f.exists() && f.length() > 0) Uri.fromFile(f) else null
}.getOrNull()

private class FocusBoundsState(
    var stage: Rect = Rect.Zero,
    var img: Rect = Rect.Zero,
)

/**
 * 点选对焦瞬时反馈：22dp 四角细括号 + 中心微点，参照主流相机 App 的轻量化对焦框。
 * 不画大圆、不画旋转弧、不加粗黑描边；点下后 650 ms 自动淡出，不遮挡画面判断。
 */
@Composable
private fun DepthFocusReticle(
    u: Float, v: Float,
    invScale: Float,
    reduceMotion: Boolean,
    onGone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settle = remember { Animatable(1.22f) }
    val alpha = remember { Animatable(1f) }
    LaunchedEffect(u, v) {
        if (reduceMotion) settle.snapTo(1f)
        else {
            settle.snapTo(1.22f)
            settle.animateTo(1f, Motion.settle())
        }
        alpha.snapTo(1f)
        delay(500)
        if (reduceMotion) alpha.snapTo(0f)
        else alpha.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
        onGone()
    }
    val amber = Dv.accent
    val shadow = Color(0x66140E09)
    Canvas(modifier.graphicsLayer { this.alpha = alpha.value }) {
        val cx = u * size.width
        val cy = v * size.height
        val s = invScale * settle.value
        val half = 11.dp.toPx() * s
        val arm = 4.2.dp.toPx() * s
        val sw = 1.15.dp.toPx() * invScale
        // 四角括号：先一层极淡暗衬保证亮部可读，再叠琥珀细线
        val corners = listOf(
            Offset(cx - half, cy - half) to Offset(1f, 1f),
            Offset(cx + half, cy - half) to Offset(-1f, 1f),
            Offset(cx - half, cy + half) to Offset(1f, -1f),
            Offset(cx + half, cy + half) to Offset(-1f, -1f),
        )
        for (alpha in listOf(0.55f, 1f)) {
            val c = if (alpha < 1f) shadow else amber
            val w = if (alpha < 1f) sw + 0.7.dp.toPx() * invScale else sw
            for ((p, d) in corners) {
                drawLine(c.copy(alpha = alpha), p, Offset(p.x + d.x * arm, p.y),
                    strokeWidth = w, cap = StrokeCap.Round)
                drawLine(c.copy(alpha = alpha), p, Offset(p.x, p.y + d.y * arm),
                    strokeWidth = w, cap = StrokeCap.Round)
            }
        }
        val dot = 1.3.dp.toPx() * invScale
        drawCircle(shadow, dot + 0.6.dp.toPx() * invScale, Offset(cx, cy))
        drawCircle(amber, dot, Offset(cx, cy))
    }
}

private fun CoroutineScope.launchDepthProgressTicker(
    expectedMs: Long,
    onProgress: (Float) -> Unit,
) = launch {
    val t0 = System.currentTimeMillis()
    while (isActive) {
        val e = System.currentTimeMillis() - t0
        onProgress((0.04f + 0.86f * (1f - kotlin.math.exp(-e / (expectedMs * 0.55f)))).coerceAtMost(0.92f))
        delay(120)
    }
}

/** 单指点选对焦 + 双指缩放/平移共用同一手势，独立成函数以免 SpektraScreen 方法体过大触发 ART VerifyError。 */
private suspend fun PointerInputScope.handleFocusAndZoom(
    size: androidx.compose.ui.unit.IntSize,
    visualRect: () -> Rect,
    onFocus: (Float, Float, Boolean) -> Unit,
    prevFocus: () -> Pair<Float, Float>,
    scaleAnim: Animatable<Float, *>,
    panAnim: Animatable<androidx.compose.ui.geometry.Offset, *>,
    animScope: CoroutineScope,
    getPreview: () -> Bitmap?,
    stageSize: () -> Pair<Int, Int>,
    onZoomIn: () -> Unit,
    slopPx: Float,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (size.width <= 0 || size.height <= 0) return@awaitEachGesture
        val w = size.width.toFloat(); val h = size.height.toFloat()
        // 舞台坐标 → 照片视觉归一化坐标；visualRect 是照片经 graphicsLayer 变换后的真实矩形
        fun uv(p: Offset): Pair<Float, Float> {
            val r = visualRect()
            return if (r.width > 1f && r.height > 1f)
                ((p.x - r.left) / r.width).coerceIn(0f, 1f) to ((p.y - r.top) / r.height).coerceIn(0f, 1f)
            else (p.x / w).coerceIn(0f, 1f) to (p.y / h).coerceIn(0f, 1f)
        }
        val (prevU, prevV) = prevFocus()
        val downAt = System.currentTimeMillis()
        var moved = false
        var last = down.position
        var zooming = false
        var prevDist = 0f
        var prevCenter = androidx.compose.ui.geometry.Offset.Zero
        val pointers = mutableMapOf(down.id to down.position)
        val (du, dv) = uv(down.position)
        onFocus(du, dv, false)
        while (true) {
            val ev = awaitPointerEvent()
            for (ch in ev.changes) {
                if (ch.pressed) pointers[ch.id] = ch.position else pointers.remove(ch.id)
            }
            if (pointers.size >= 2) {
                if (!zooming) {
                    zooming = true
                    onFocus(prevU, prevV, false)
                }
                val pts = pointers.values.take(2)
                val dist = (pts[0] - pts[1]).getDistance()
                val center = (pts[0] + pts[1]) / 2f
                if (prevDist > 1f) {
                    val zoom = (dist / prevDist).coerceIn(0.5f, 2f)
                    val ns = (scaleAnim.value * zoom).coerceIn(1f, 4f)
                    if (kotlin.math.abs(zoom - 1f) > 0.02f && ns > 1.06f) onZoomIn()
                    val panNow = panAnim.value
                    val delta = center - prevCenter
                    animScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        scaleAnim.snapTo(ns)
                        if (zoom <= 1.0001f) {
                            val mul = if (ns > 1f) ns else 1f
                            val ib = getPreview()
                            val iw = ib?.width ?: 0; val ih = ib?.height ?: 0
                            val (pwStage, phStage) = stageSize()
                            val dw = if (iw > 0 && ih > 0 && pwStage > 0)
                                minOf(pwStage.toFloat(), phStage.toFloat() * iw / ih) else pwStage.toFloat()
                            val dh = if (iw > 0 && ih > 0 && phStage > 0)
                                minOf(phStage.toFloat(), pwStage.toFloat() * ih / iw) else phStage.toFloat()
                            val mx = maxOf(0f, (dw * ns - pwStage) / 2f)
                            val my = maxOf(0f, (dh * ns - phStage) / 2f)
                            panAnim.snapTo(androidx.compose.ui.geometry.Offset(
                                (panNow.x + delta.x * mul).coerceIn(-mx, mx),
                                (panNow.y + delta.y * mul).coerceIn(-my, my)))
                        }
                    }
                }
                prevDist = dist; prevCenter = center
                ev.changes.forEach { it.consume() }
            } else if (!zooming) {
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (c.positionChanged()) {
                    last = c.position
                    if ((last - down.position).getDistance() > slopPx) {
                        moved = true
                        c.consume()
                        val (mu, mv) = uv(last)
                        onFocus(mu, mv, false)
                    }
                }
                if (!c.pressed) break
            }
            if (pointers.isEmpty()) break
        }
        if (!zooming) {
            val longHold = !moved && System.currentTimeMillis() - downAt > 400L
            if (longHold) onFocus(prevU, prevV, false)
            else {
                val (cu, cv) = uv(last)
                onFocus(cu, cv, true)
            }
        }
    }
}

/**
 * [第 9 轮 P0-3 / §2.3] 冲洗页与引擎弹层共用的引擎铭牌：透明底透出 skin_panel_body
 * 颗粒与横向光带，只用左右内缩 16dp 的 1dp track 细框 + 选中 1px 上缘高光 +
 * panelTop α0.06 顶部渐变；禁止 panelTop / panel 不透明平涂与独立颗粒卡。
 */
@Composable
private fun EngineNameplate(
    index: Int,
    kind: EngineKind,
    desc: String,
    selected: Boolean,
    fotuReady: Boolean,
    fotuUnavailableReason: String?,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(4.dp)
    val hi = if (DvTheme.night.value) Color(0xFF6E6B68) else Color.White.copy(alpha = 0.7f)
    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = Dv.Space.gutter, vertical = 4.dp)
            .clip(shape)
            .drawBehind {
                if (selected) {
                    drawRect(
                        Brush.verticalGradient(
                            listOf(Dv.panelTop.copy(alpha = 0.06f), Color.Transparent),
                            endY = size.height * 0.6f,
                        ),
                        size = Size(size.width, size.height * 0.6f),
                    )
                    drawLine(hi, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
                }
            }
            .border(1.dp, Dv.track.copy(alpha = if (selected) 0.85f else 0.55f), shape)
            .iosTap(pressDim = 0.72f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("%02d".format(index), color = Dv.label3, fontSize = 10.sp,
                fontFamily = Dv.mono, modifier = Modifier.width(24.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(kind.label, color = Dv.label1, fontSize = 17.sp,
                    fontFamily = Dv.nameSerif, fontWeight = FontWeight.Normal)
                Spacer(Modifier.height(2.dp))
                Text(desc, color = Dv.label3, fontSize = 11.sp,
                    lineHeight = 14.sp, maxLines = 2)
                if (kind == EngineKind.FOTU && !fotuReady) {
                    Spacer(Modifier.height(4.dp))
                    Text("未安装：" + (fotuUnavailableReason ?: "缺少引擎库或胶片档案"),
                        color = Dv.red, fontSize = 11.sp, lineHeight = 14.sp)
                }
            }
            if (selected) {
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(4.dp).clip(CircleShape).background(Dv.accentText))
                Spacer(Modifier.width(4.dp))
                Text("当前", color = Dv.accentText, fontSize = 12.sp)
            }
        }
    }
}
