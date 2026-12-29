@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.spektra.android

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as GeomSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 机内相机。
 *
 * ## 分层
 *
 *  · [CamProbe]  这台机器有哪几颗镜头（扫描一次，缓存）
 *  · [CamEngine] Camera2 会话：开关、换绑、下发参数、拍照
 *  · [CamGl]     取景器：方向交给 SurfaceTexture，自己做等比裁切 + 查找表 + 直方图
 *  · [ProCam]    取景台的零件：取景卡、浮层读数、刻度轨、圆键、分段
 *  · 本文件      整机布局与交互
 *
 * ## 版面（r138 起）
 *
 * 竖屏。三层，上面两层是"看"，下面一层是"调"：
 *
 * ```
 *  ┌──────────────────────────────────────┐
 *  │ ‹ 退出   11/36 ROLL          ☾  ⋯   │  顶条
 *  │ ┌──────────────────────────────────┐ │
 *  │ │ ▁▃▅ 直方图 APERTURE f/1.8  ISO  │ │  取景卡
 *  │ │         SHUTTER 1/125  WB AUTO   │ │  （圆角 28、双层投影、
 *  │ │                                  │ │    发丝内沿）
 *  │ │                                  │ │
 *  │ │ ⌐        f/1.8        ¬          │ │  卡底：快门选择器
 *  │ │          1/125                   │ │
 *  │ └──────────────────────────────────┘ │
 *  │ [4:3] [ WB 自动 ] [▦] [闪光无] [⟲]  │  操作台一排
 *  │ [  45   50 MM   55  ] [ -0.3 0.0 ]  │  两根刻度轨
 *  │  (◎)      ( 快门 )      (▤)        │  三颗圆键
 *  │ [焦距·EV │ ISO·快门 │ 画幅·对焦]   │  分段（换两根轨在量什么）
 *  └──────────────────────────────────────┘
 * ```
 *
 * 取景卡的大小跟着**画幅**走（4:3 / 1:1 / 16:9），卡顶那块读数玻璃点一下收起、
 * 再点展开 —— 构图时它不该是画面里最实的一块。
 *
 * ## 三条贯穿始终的规矩
 *
 *  1. **读数压在画面上，不占版面。** 曝光四参数与直方图是一张浮在取景卡上的
 *     玻璃片；离开画面就没有第二处显示它们。
 *  2. **每一个控件都连着真东西。** 焦距轨滚到另一颗镜头的原生倍率就真的换那颗；
 *     快门选择器左右两格是真快门档；分段切换的是下面那两根轨在量什么。
 *  3. **皮肤只换色，不换版。** 浅色靠投影分层，深色靠描边分层（见 [CamLook]）。
 */
@Composable
fun CameraScreen(
    engine: SpektraEngine?,
    film: String,
    print: String,
    /** 冲洗：单张进编辑器，多张走批量。第二个参数是这一卷的胶片型号。 */
    onDevelop: (List<Uri>, String, String) -> Unit,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val config = LocalConfiguration.current
    val view = LocalView.current

    // ---------------------------------------------------------------- 权限
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var lastLocation by remember { mutableStateOf<android.location.Location?>(null) }
    val locLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { ok ->
        if (ok) {
            runCatching {
                val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
                @Suppress("MissingPermission")
                lastLocation = lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)
                    ?: lm.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER)
            }
        }
    }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { ok ->
        granted = ok
        if (!ok) Diagnostics.log("cam", "相机权限被拒绝")
    }
    LaunchedEffect(Unit) { if (!granted) permLauncher.launch(Manifest.permission.CAMERA) }

    DisposableEffect(Unit) {
        val w = (view.context as? Activity)?.window
        w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    // ---------------------------------------------------------------- 竖屏
    //
    // [r138] 照参考图换成竖持：取景在上一半、操作台在下半，右手拇指自然落在
    // 快门与两根刻度轨上。上一版是横着拿的塑料小相机（左右各一条侧栏），
    // 那套版面的前提是"整块屏幕就是机身"，而参考图的前提是"屏幕是一台仪器的
    // 面板"——后者不需要把机身画出来，取景器可以直接占满上半屏。
    DisposableEffect(Unit) {
        val act = ctx as? Activity
        val win = act?.window
        val prevOrientation = act?.requestedOrientation
        val insets = win?.let { WindowCompat.getInsetsController(it, it.decorView) }
        runCatching {
            act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            insets?.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            runCatching {
                insets?.show(WindowInsetsCompat.Type.systemBars())
                // [r121] 机身是暗的，退出后主界面是米白的 —— 图标必须翻回来
                insets?.isAppearanceLightStatusBars = true
                insets?.isAppearanceLightNavigationBars = true
                act?.requestedOrientation =
                    prevOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    // ---------------------------------------------------------------- 设备
    val cam = remember { CamEngine(ctx) }
    val gl = remember { CamGl(ctx) }
    val cfg = remember { CamCfg.load(ctx) }
    DisposableEffect(Unit) {
        CamClick.prepare(ctx)
        CamClick.enabled = cfg.sound
        // [r171.9.96] 先撤 GLSurfaceView 黑层再释放相机：避免切回调节模式时
        // 取景框的黑底挂在窗口上 3~4 秒才消失。
        onDispose { gl.shutdown(); cam.release() }
    }

    var scan by remember { mutableStateOf<CamScan?>(null) }
    var caps by remember { mutableStateOf<CamCaps?>(null) }
    var lens by remember { mutableStateOf<Lens?>(null) }
    var facing by remember { mutableIntStateOf(CameraCharacteristics.LENS_FACING_BACK) }
    var anchorIdx by remember { mutableIntStateOf(-1) }
    var previewInfo by remember { mutableStateOf("—") }
    /** 真正用于拍照的尺寸 —— 用户抱怨"像素低"时要能当场看见是多少 MP。 */
    var captureInfo by remember { mutableStateOf("") }
    // 最近一次对焦的归一化坐标（相机 buffer 系），供照搬的 Photon 深度虚化用。
    val focusNorm = remember { mutableStateOf(0.5f to 0.5f) }
    // 照搬 Photon 的 guided-filter 深度虚化处理器（MiDaS 模型按需加载，页面级复用）。
    val bokehProcessor = remember {
        com.hinnka.mycamera.processor.DepthBokehProcessor(ctx)
    }
    DisposableEffect(Unit) { onDispose { bokehProcessor.close() } }
    var err by remember { mutableStateOf<String?>(null) }
    var tweaks by remember { mutableStateOf<List<CamVendor.Tweak>>(emptyList()) }
    var enabledTweaks by remember { mutableStateOf<Set<String>>(emptySet()) }
    /** 这台机器（当前这颗镜头）到底有没有闪光灯 —— 以引擎按逻辑相机判定为准。 */
    var flashReady by remember { mutableStateOf(false) }
    /** 这颗镜头能不能真出 RAW（REQUEST_AVAILABLE_CAPABILITIES 里有 RAW 才算）。 */
    var rawCapable by remember { mutableStateOf(false) }

    // ---------------------------------------------------------------- 胶卷
    //
    // 相机拍的每一张都落进"卷"里：一卷一个胶片型号、固定张数，拍满自动换下一卷。
    // 卷本身是长期数据（filesDir/rolls），不是这次会话的临时列表 —— 退出、重进、
    // 重启都在；冲洗时按**卷上那支胶片**走，而不是"现在界面选的是哪支"。
    var rolls by remember { mutableStateOf(RollStore.load(ctx)) }
    /** 手上这一卷：柜子里最后一卷没拍满的。全满了就等下一次快门自动开新卷。 */
    val curRoll = rolls.lastOrNull { !it.full }
    // r153：逐张临时覆盖。null = 跟随当前卷；非 null = 这一张（或这几张）用选的胶片。
    // 拍完一张后按 overrideOnce 决定是否自动清除（"仅下一张"模式）。
    var overrideFilm by remember { mutableStateOf<String?>(null) }
    var overridePrint by remember { mutableStateOf<String?>(null) }
    var overrideOnce by remember { mutableStateOf(false) }
    // r154：底部浮现的胶片选择面板开关（不再是单独一页）
    var filmPickerOpen by remember { mutableStateOf(false) }
    // "装进本卷"但手上没卷时，记住下次开卷用什么胶片
    var pendingRollFilm by remember { mutableStateOf<String?>(null) }
    var pendingRollPrint by remember { mutableStateOf<String?>(null) }
    val activeFilm = overrideFilm ?: curRoll?.stock ?: pendingRollFilm ?: film
    val activePrint = overridePrint ?: curRoll?.print ?: pendingRollPrint ?: print
    // r153.4：cam.onJpeg 是赋给外部引擎对象的回调，Compose 重组不保证重新赋值整个
    // lambda（尤其 state 派生值变化时）。用 rememberUpdatedState 钉住"当前胶片"，
    // 回调执行时读 .value 才是快门那一刻的真实值 —— 否则逐张选的胶片落盘会丢。
    val activeFilmNow = rememberUpdatedState(activeFilm)
    val activePrintNow = rememberUpdatedState(activePrint)
    val overrideNow = rememberUpdatedState(overrideFilm != null)

    val anchorList = remember(scan, facing) { scan?.anchors(facing).orEmpty() }
    // 1× 的定义必须是"这一朝向里最短的那颗"，不是"最接近 26mm" —— 后者会把
    // 14mm 超广角当成 1×，主摄显示成 1.6×。
    val baseZoom = remember(anchorList) {
        anchorList.minByOrNull {
            abs(kotlin.math.ln(it.intrinsicZoom.coerceAtLeast(0.05f).toDouble()))
        }?.intrinsicZoom?.takeIf { it > 0f } ?: 1f
    }
    // 当前这一面的下标**以真正开着的那颗镜头为准**。
    //
    // 上一版是先信 `anchorIdx`、拿 key 兜底，于是只要有一次 `onScan` 重新报到、
    // 或换面回来把 `anchorIdx` 复位，它就会指到错的那一格：胶囊高亮在 3×、内部
    // 却以为自己是 1× —— 再点 1× 就被"已经在这颗镜头上"的判断悄悄吃掉。
    // 现在反过来了：`lens.key` 说话，`anchorIdx` 只是它还没回来时的临时值。
    val curIdx = anchorList.indexOfFirst { it.key == lens?.key }
        .let { if (it >= 0) it else if (anchorIdx in anchorList.indices) anchorIdx else -1 }
    /**
     * 胶囊上摊开的就是这张表。
     *
     * 扫描还没回来时先摆当前这一颗，免得出现一条空胶囊；一旦扫到就整张换掉。
     * **点哪格、显示哪格、切哪颗，必须是同一张表** —— 以前显示用一张、点击去查
     * 另一张（anchorList），两张对不上时点下去就什么都不发生。
     */
    val pillLenses = if (anchorList.isNotEmpty()) anchorList else listOfNotNull(lens)

    // ---------------------------------------------------------------- 可调状态
    var zoom by remember { mutableFloatStateOf(1f) }
    // r163：捏合手势里要读"这一帧"的倍率，rememberUpdatedState 保证不读到旧闭包
    val zoomNow = androidx.compose.runtime.rememberUpdatedState(zoom)
    var ev by remember { mutableIntStateOf(0) }
    var flash by remember { mutableIntStateOf(CamFlash.OFF) }
    var timer by remember { mutableIntStateOf(cfg.timer) }

    var manualShutter by remember { mutableStateOf(false) }
    var manualIso by remember { mutableStateOf(false) }
    var manualFocus by remember { mutableStateOf(false) }
    var iso by remember { mutableIntStateOf(400) }
    var shutterNs by remember { mutableLongStateOf(1_000_000_000L / 125) }
    var diopter by remember { mutableFloatStateOf(0f) }
    var awbMode by remember { mutableIntStateOf(CaptureRequest.CONTROL_AWB_MODE_AUTO) }
    /** 测光模式：0 矩阵 1 中央重点 2 点测光。 */
    var meterMode by remember { mutableIntStateOf(0) }
    /** 手动对焦峰值：默认关，辅助工具按需开，不污染成片。 */
    var focusPeak by remember { mutableStateOf(false) }
    /** r171.4：预览引擎 0=质感LUT 1=完整LUT 2=逐帧引擎。 */
    var previewEngine by remember { mutableIntStateOf(0) }
    /** 连拍时直接烘进 JPEG 的 LUT，与取景器当前胶片一致。 */
    var captureLut by remember { mutableStateOf<ByteArray?>(null) }
    var burstCount by remember { mutableIntStateOf(0) }
    val frameLock = remember { Any() }
    val pendingFrames = remember { mutableListOf<ByteArray>() }
    val liveFrames = remember { mutableListOf<android.graphics.Bitmap>() }
    val liveLock = remember { Any() }
    var reading by remember { mutableStateOf<CamEngine.Reading?>(null) }
    /** 曝光/对焦锁定。换镜头、换朝向时必须松开：那是另一颗 sensor 的测光。 */
    var aeLocked by remember { mutableStateOf(false) }

    // ---------------------------------------------------------------- 界面状态
    var page by remember { mutableStateOf(CamPage.Camera) }
    /** 专业模式：不是另一个页面，而是把左栏换成四根滚轮 —— 调参数时画面一直在。 */
    var proMode by remember { mutableStateOf(false) }
    /**
     * 专业模式里正在调的那一项（0=ISO 1=快门 2=EV 3=对焦 4=白平衡）。
     *
     * r84 起参数不再占左栏：它变成取景框底缘一行刻字，点哪一项就在那一行下面
     * 浮出一颗齿轮。选中的项是唯一持有齿轮的项 —— 所以任何时刻只有一颗齿轮，
     * 画面也只在最底缘被占掉 36dp。
     */
    // 专业模式里正在拧的那一行（0=ISO 1=快门 2=EV 3=对焦）：只影响配色，不改值
    var proRow by remember { mutableIntStateOf(0) }
    /** 卷柜里正在看的那一卷。null = 没打开具体某一卷。 */
    var rollOpen by remember { mutableStateOf<String?>(null) }
    var countdown by remember { mutableIntStateOf(0) }
    /**
     * 一闪而过的一行提示（闪光档位、参数被镜头夹住…）。
     *
     * 这些机构都是"拨一下就换"的，换完需要一句确认；但确认**不能常驻**，更不能
     * 在画面上出现两处。所以它复用画面下缘那条提示（`CamNotice`）的**同一个位置**，
     * 只存在 1.5 秒，然后让位给常驻状态。
     *
     * [noticeSeq] 只做钥匙：连着拨两下同一个值，计时器也要重新开始。
     */
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeSeq by remember { mutableIntStateOf(0) }
    fun notify(msg: String) { notice = msg; noticeSeq++ }

    var dcpProfiles by remember { mutableStateOf(Dcp.list(ctx)) }
    var dcpSelected by remember { mutableStateOf(Dcp.selected(ctx)?.name) }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) notify(if (SettingsBackup.restore(ctx, uri)) "设置已还原，重启应用生效" else "设置还原失败")
    }
    val dcpLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val p = Dcp.import(ctx, uri)
            dcpProfiles = Dcp.list(ctx)
            dcpSelected = p?.name
            notify(if (p != null) "DCP 已导入：${p.name}" else "DCP 解析失败")
        }
    }

    /**
     * 快门帘：**只发生在取景框里**。
     *
     * 上一版每拍一张整个屏幕白闪一下 —— 那是"闪光灯亮了"的语义，不是"快门开了"。
     * 真机的快门是两片帘子从上下合拢再张开，所以这里画的就是这个：110ms 合拢、
     * 200ms 张开，发生在取景窗之内，机壳、按键、画面边缘一律不动。
     */
    var shutterBeat by remember { mutableIntStateOf(0) }
    val shutterAnim = remember { Animatable(0f) }
    fun pulseShutter() {
        shutterBeat++
        // 快门声 + 重震。关闭「机械声」时只留震动（有些场合必须静音）。
        if (cfg.sound) Feel.shutter(ctx) else Haptics.detent(ctx)
    }
    var switching by remember { mutableStateOf(false) }
    /** 换镜头的冷却窗口（uptimeMillis）。连点焦段时只认第一下。 */
    var switchGuardUntil by remember { mutableLongStateOf(0L) }
    /** 长按焦段格弹出的"机身支持的焦段"选择条。 */
    var lensPicker by remember { mutableStateOf(false) }
    /** 换镜头冷却期内又点了别的焦段：排队，落地后补切。-1 = 没有。 */
    var pendingAnchor by remember { mutableIntStateOf(-1) }
    var frozen by remember { mutableStateOf<Bitmap?>(null) }
    var frozenAlpha by remember { mutableFloatStateOf(0f) }
    val frozenFade by animateFloatAsState(frozenAlpha, tween(if (frozenAlpha > 0f) 60 else 260))
    var focusRing by remember { mutableStateOf<Offset?>(null) }
    // [r105] 长按锁 AE/AF 时要锁在"按下的那一点"，而 detectTapGestures 的
    // onLongPress 不给坐标 —— 只能从 onPress 里先把落点记下来。
    var pressAt by remember { mutableStateOf(Offset.Zero) }
    var hist by remember { mutableStateOf(IntArray(0)) }
    /** 取景校准面板：边看边拧，选完立刻生效并记住。 */
    var calPanel by remember { mutableStateOf(false) }
    /** 在画面上拖曝光时，中间浮一下"EV +0.7"。次数当钥匙，重复拖也能重新计时。 */
    var evBadge by remember { mutableIntStateOf(0) }
    // r164：捏合时在画面中央浮一下倍率，松手 0.9s 消失 —— 让缩放"看得见"，
    // 也方便判断到底有没有响应（之前完全没有反馈，看着就像没反应）。
    var zoomBadge by remember { mutableStateOf<String?>(null) }
    /** 首次进来的操作提示：教一次就够，之后不再挡视线。 */
    var hint by remember {
        mutableStateOf(
            !ctx.getSharedPreferences("cam_prefs", Context.MODE_PRIVATE)
                .getBoolean("hintDone", false)
        )
    }
    val maxZoomNow by rememberUpdatedState(caps?.maxZoom ?: 8f)

    // ---------------------------------------------------------------- 滚轮档位
    //
    // 滚轮上必须是**真实存在**的档位：ISO 只列这颗 sensor 支持的整档，
    // 变焦只列到这颗镜头实际能到的倍率。列了做不到的值，轮子就是在撒谎。
    val isoStops = remember(caps?.isoRange) {
        val r = caps?.isoRange ?: (100..6400)
        listOf(
            50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800,
            1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400,
            8000, 10000, 12800, 16000, 20000, 25600, 32000, 51200,
        ).filter { it in r }.ifEmpty { listOf(r.first, r.last) }
    }
    // 第 0 档是 "A"：真机 ISO 盘上的自动档，滚回去就是自动
    val isoLabels = remember(isoStops) { listOf("A") + isoStops.map { it.toString() } }
    val isoIdx = remember(manualIso, iso, isoStops) {
        if (!manualIso) 0
        else {
            // 找不到"第一个 >= 当前 ISO 的档"说明手上的值比这颗镜头的最高档还高
            // （长焦上限 1119，档位表只排到 1000）。那时轮子该停在最后一档，
            // 而不是跳回 "A" —— 那会谎报"现在是自动"。
            val k = isoStops.indexOfFirst { it >= iso }
            if (k < 0) isoStops.lastIndex + 1 else k + 1
        }
    }
    // 变焦轮走的是**界面上那个倍率**（0.5× / 1× / 2×…），不是引擎内部的 zoom 系数。
    // 否则站在长焦上时，轮子写 1×、画面其实是 2×，越拧越糊涂。
    val curLensRatio = remember(lens, baseZoom) {
        ((lens?.intrinsicZoom ?: baseZoom) / baseZoom).coerceAtLeast(0.1f)
    }
    // r163：焦段档位只列**光学镜头**，和标准相机 App 一致（0.5× / 1× / 2× / 3×）。
    // 之前列了 18 档（0.5/0.6/0.8/1/1.2/1.5/2/2.5/3/4/5/6/8/10/12/15/20/30），
    // 大部分是数码变焦档——标准做法是数码变焦靠双指捏合连续调，不占固定档位。
    val zoomStops = remember(anchorList, baseZoom) {
        anchorList.map { (it.intrinsicZoom / baseZoom).coerceAtLeast(0.1f) }
            .distinctBy { (it * 10f).roundToInt() }
            .sorted()
            .ifEmpty { listOf(1f) }
    }
    val zoomLabels = remember(zoomStops) { zoomStops.map { CamOpticsLabels.zoomLabel(it) } }

    // ---- PRO 四根轮子的档位 ----
    //
    // 和 ISO 轮同一条规矩：只列这颗 sensor 真有的档。第 0 档是 "A"（自动），
    // 拧回 0 就等于把手动放开 —— 专业模式里也要能一键退回自动，不能只能进不能出。
    val shutterStops = remember(caps?.shutterRange) {
        CamRulerSpec.shutterValues(caps?.shutterRange ?: (1L..1L))
    }
    val shutterLabels = remember(shutterStops) {
        listOf("A") + shutterStops.map { CamRulerSpec.shutterLabel(it) }
    }
    val shutterIdx = remember(manualShutter, shutterNs, shutterStops) {
        if (!manualShutter || shutterStops.isEmpty()) 0
        else shutterStops.indexOfFirst { it >= shutterNs }
            .let { if (it < 0) shutterStops.lastIndex else it } + 1
    }
    val evStops = remember(caps?.evRange) { (caps?.evRange ?: (-6..6)).toList() }
    val evLabels = remember(evStops, caps?.evStep) {
        evStops.map { CamRulerSpec.evLabel(it.toFloat(), caps?.evStep ?: (1f / 3f)) }
    }
    val evIdx = remember(evStops, ev) { evStops.indexOf(ev).coerceAtLeast(0) }
    // 0 档印 "0.0" 而不是 "±0.0"：刻度轨上那一格是"没有补偿"，不是"正负零点零"。
    val evRailLabels = remember(evLabels) { evLabels.map { if (it == "±0.0") "0.0" else it } }
    val focusStops = remember(caps?.minFocusDiopter) {
        CamRulerSpec.focusValues(caps?.minFocusDiopter ?: 0f)
    }
    val focusLabels = remember(focusStops) { listOf("AF") + focusStops.map { CamRulerSpec.focusLabel(it) } }
    val focusIdx = remember(manualFocus, diopter, focusStops) {
        if (!manualFocus || focusStops.isEmpty()) 0
        else (focusStops.indices.minByOrNull { abs(focusStops[it] - diopter) } ?: 0) + 1
    }
    // 白平衡：专业模式的第五项。机身上没有专门的 WB 盘，就让它跟其余四项同排。
    val awbIdx = remember(awbMode) {
        CamRulerSpec.awbPresets.indexOfFirst { it.first == awbMode }.coerceAtLeast(0)
    }
    // 白平衡读数：专业模式那行字里要显示，所以给出拉丁缩写（等宽字体没有中文，
    // 写"自动"会掉成豆腐块）。
    val awbLabels = remember {
        // 等宽字体没有中文，写"自动"会掉成豆腐块 —— 这里用机身上惯用的拉丁缩写，
        // 顺序与 CamRulerSpec.awbPresets 严格一致。
        listOf("AUTO", "DAY", "CLOUD", "SHADE", "TUNG", "FLUO")
    }

    val zoomIdx = remember(zoomStops, curLensRatio, zoom, switching, anchorIdx, anchorList, baseZoom) {
        // 换镜头那一小段时间里：`zoom` 已经被复位成 1×、`lens` 还是**旧的那颗**，
        // 按 `curLensRatio * zoom` 算出来就是旧镜头的 1×（也就是默认档）——
        // 用户看到的就是"刚点的 3× 自己跳回 1×"（r148 修的正是这个）。
        // 所以切换中直接按**目标下标**显示。
        val shown = if (switching && anchorIdx in anchorList.indices) {
            anchorList[anchorIdx].intrinsicZoom / baseZoom
        } else curLensRatio * zoom
        val i = zoomStops.indexOfLast { it <= shown + 0.03f }
        if (i < 0) 0 else i
    }

    LaunchedEffect(cfg) {
        snapshotFlow { cfg.persistKey() }.distinctUntilChanged().collect { cfg.save(ctx) }
    }
    LaunchedEffect(cfg.sound) { CamClick.enabled = cfg.sound }

    // ---------------------------------------------------------------- 引擎回调
    DisposableEffect(cam, gl) {
        gl.onSurfaceReady = { surface -> cam.start(surface) }
        cam.onFrameProbe = { gl.framesSeen() }
        cam.onBurstCount = { n -> gl.post { burstCount = n } }
        cam.onLockLost = {
            gl.post {
                aeLocked = false
                notify("场景变化 · 已恢复连续对焦")
            }
        }

        cam.onScan = { s ->
            val list = s.anchors(cam.facing)
            val base = s.base(cam.facing)
            gl.post {
                scan = s
                facing = cam.facing
                // 扫描回来时**优先认当前这颗**：正在 3× 上就还指 3×，不要退回 1×。
                // 上一版每次都复位到基准镜头，胶囊高亮和内部下标就会从这里开始错位。
                anchorIdx = list.indexOfFirst { it.key == lens?.key }.takeIf { it >= 0 }
                    ?: list.indexOfFirst { it.key == base?.key }.coerceAtLeast(0)
                Diagnostics.log(
                    "cam",
                    "焦段胶囊 这一面 ${list.size} 格：" +
                        list.joinToString(" | ") { it.zoomText + " " + it.equivText },
                )
            }
        }
        cam.onCaps = { c ->
            val t = runCatching {
                CamVendor.tweaks(
                    ctx.getSystemService(android.hardware.camera2.CameraManager::class.java)
                        .getCameraCharacteristics(c.lens.physicalId ?: c.lens.openId)
                )
            }.getOrDefault(emptyList())
            gl.post {
                caps = c
                lens = c.lens
                // 朝向以**真正开着的这颗**为准。以前只在扫描那一次同步，翻转之后界面
                // 还按后摄算镜头表，于是"这一面只有一颗"—— 报的就是前摄那颗。
                facing = c.lens.facing
                tweaks = t
                flashReady = cam.flashReady()
                rawCapable = cam.rawCapable()

                // ---------- PRO 与镜头的联动 ----------
                //
                // 四根滚轮上的档位本来就是按 `caps` 现算的（换镜头就换表），但**手上
                // 已经拧到的值**不会自己跟着走：主摄能到 ISO 3200，换到 3× 长焦
                // 上限只有 1119，轮子还写着 3200、引擎却把它夹到 1119 —— 读数在撒谎。
                // 所以每换一颗 sensor，把手上这四档参数按新能力夹一遍，夹住的当场
                // 说明一句，而不是让用户对着一个做不到的数字拧。
                val clamped = ArrayList<String>(3)
                val isoR = c.isoRange
                if (iso !in isoR) {
                    iso = iso.coerceIn(isoR.first, isoR.last)
                    clamped += "ISO $iso"
                }
                val shR = c.shutterRange
                if (shR.first > 0L && shutterNs !in shR) {
                    shutterNs = shutterNs.coerceIn(shR.first, shR.last)
                    clamped += CamRulerSpec.shutterLabel(shutterNs.toFloat())
                }
                if (!c.manualSensor && (manualIso || manualShutter)) {
                    // 这颗头没有 MANUAL_SENSOR：手动曝光根本下不去，界面必须回到 A，
                    // 否则又是"看起来拧了、其实引擎在自动"。
                    if (manualIso) { manualIso = false; clamped += "ISO A" }
                    if (manualShutter) { manualShutter = false; clamped += "S A" }
                }
                val mf = c.minFocusDiopter
                if (mf <= 0f) {
                    if (manualFocus) { manualFocus = false; clamped += "AF" }
                } else if (diopter > mf) {
                    diopter = mf
                }
                val evR = c.evRange
                if (ev !in evR) {
                    ev = ev.coerceIn(evR.first, evR.last)
                    cam.setEv(ev)
                    clamped += CamRulerSpec.evLabel(ev.toFloat(), c.evStep)
                }
                // 白平衡：这颗头没登记的预设不能留（引擎会悄悄退回 AUTO）
                if (awbMode != CaptureRequest.CONTROL_AWB_MODE_AUTO &&
                    c.awbModes.isNotEmpty() && awbMode !in c.awbModes
                ) {
                    awbMode = CaptureRequest.CONTROL_AWB_MODE_AUTO
                    clamped += "WB AUTO"
                }

                // 手上是手动，就把夹过的值重新推给引擎：新会话要立刻按这套参数出帧，
                // 而不是等用户再去拨一下轮子。
                if (manualIso || manualShutter) cam.setManualExposure(true, iso, shutterNs)
                if (manualFocus && mf > 0f) cam.setManualFocus(true, diopter)
                cam.setAwbMode(awbMode)
                if (clamped.isNotEmpty()) notify("已按 ${c.lens.role.text} 收进：" + clamped.joinToString(" / "))
            }
        }
        cam.onPreviewSize = { size ->
            gl.setBufferSize(size.width, size.height)
            gl.post {
                previewInfo = "${size.width}×${size.height}"
                // onCaps 可能早于"绑定哪颗镜头"发生，那时 rawCapable 只能算 false。
                // 每次真正建会话（换镜头 / 换画幅都会走到这里）再问一次。
                rawCapable = cam.rawCapable()
            }
        }
        cam.onReady = { size ->
            gl.post {
                previewInfo = "${size.width}×${size.height}"
                // 2 s 后把 GL 侧的收帧数记一行：黑屏时这是唯一能分清"相机不出帧"
                // 与"出了帧但没画出来"的证据（见 CamGl.framesSeen）。
                val f0 = gl.framesSeen()
                gl.postDelayed({
                    val n = gl.framesSeen() - f0
                    Diagnostics.log(
                        "cam",
                        "取景 2 s 收帧 $n 着色器=${gl.shaderStatus()}" +
                            if (n == 0) "（无帧：相机没往取景面写）" else "",
                    )
                }, 2000)
            }
        }
        cam.onCaptureSize = { size ->
            val mp = ((size.width.toLong() * size.height) / 1_000_000.0)
            gl.post {
                // 整数就写整数，不是整数就如实写一位小数 —— 4096×3072 是 12.6MP，
                // 写成 "13MP" 会让人以为档位被偷偷改了。
                captureInfo = if (abs(mp - mp.roundToInt()) < 0.08) "${mp.roundToInt()}MP"
                else String.format(Locale.US, "%.1fMP", mp)
            }
        }
        cam.onFirstFrame = { gl.post { frozenAlpha = 0f; switching = false } }
        cam.onReading = { r ->
            gl.post {
                reading = r
                if (!manualIso && r.iso > 0) iso = r.iso
                if (!manualShutter && r.shutterNs > 0) shutterNs = r.shutterNs
                if (!manualFocus && r.diopter >= 0f) diopter = r.diopter
            }
        }
        cam.onJpeg = { bytes, deg, shotTs ->
            // 快门当下的读数写进帧元数据：冲洗时能知道这张是按什么条件拍的，
            // 也让"这一卷是什么胶片"有据可查。
            val isoAtShot = reading?.iso?.takeIf { it > 0 } ?: iso
            val shutterAtShot = reading?.shutterNs?.takeIf { it > 0 } ?: shutterNs
            val evAtShot = ev
            // r153：快门这一刻的胶片快照 —— lambda 在后台线程跑，state 可能已经变了，
            // 必须在回调入口就把"这张用什么胶片"钉死。
            val filmAtShot = activeFilmNow.value
            val printAtShot = activePrintNow.value
            val overrideAtShot = overrideNow.value
            val stackModeAtShot = cfg.stackMode
            val stackCountAtShot = cfg.stackCount
            val apertureAtShot = cfg.virtualAperture
            val focusAtShot = reading?.diopter ?: 0f
            // r148.4：落盘挂在进程级 [saveScope] 上，不再用页面 scope。
            // 原来这里取消得比写盘快得多（encode + writeBytes 常常几百毫秒），
            // 按快门后立刻返回就是一整张底片丢失，而且连"失败"都来不及显示。
            saveScope.launch {
                val collected = synchronized(frameLock) {
                    if (stackModeAtShot == Computational.OFF) bytes
                    else {
                        pendingFrames += bytes
                        if (pendingFrames.size >= stackCountAtShot) {
                            // 多帧合成：优先用 PhotonCamera 1.17.1.1 的原生堆栈
                            // （LK 光流对齐 + 结构张量核回归 + 鲁棒融合，验证过的实现），
                            // 失败再回退到自写的 Computational.stack，最后退回第一帧原片。
                            // 宁可没有多帧收益，也不能让用户按了快门却一张都没存下来。
                            val shotList = pendingFrames.toList()
                            val out = try {
                                com.hinnka.mycamera.processor.MultiFrameStacker
                                    .stackJpegs(shotList, stackModeAtShot)
                            } catch (e: Throwable) {
                                android.util.Log.e("SpektraDiag", "Photon stack failed: ${e.message}")
                                null
                            } ?: try {
                                Computational.stack(shotList, stackModeAtShot)
                            } catch (e: Throwable) {
                                android.util.Log.e("SpektraDiag", "stack failed: ${e.message}")
                                null
                            } ?: pendingFrames.firstOrNull()
                            pendingFrames.clear()
                            out
                        } else null
                    }
                } ?: return@launch
                // 方向：照搬 Photon 的做法——像素真正转正 + EXIF=NORMAL，
                // 不留给查看器去读标记（某些环节不读，竖拍就左旋 90°）。
                var fixed = CamExif.upright(collected, deg)
                // r83.1：若这一枪有 16-bit 原始底片（YUV native 出图），用照搬的 Photon
                // 渲染器（NLM 降噪 + 锐化）从 16-bit 重渲出更清楚的 8-bit 照片。
                // 失败/无底片一律保留 native 直出的 8-bit，绝不丢片。
                val jxl = java.io.File(ctx.filesDir, "rolls/_raw16/f_$shotTs.jxl")
                if (jxl.exists()) {
                    val rendered = PhotonRender.render(jxl.absolutePath)
                    if (rendered != null) {
                        val bos = java.io.ByteArrayOutputStream()
                        if (rendered.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, bos)) {
                            fixed = bos.toByteArray()
                        }
                        rendered.recycle()
                    }
                }
                val loc = lastLocation
                if (cfg.saveGps && loc != null) {
                    fixed = CamExif.setGps(fixed, loc.latitude, loc.longitude, loc.altitude)
                }
                val graded = if (burstCount > 0 || stackModeAtShot != Computational.OFF) captureLut?.let {
                    CamLut.applyToJpeg(fixed, it)
                } ?: fixed else fixed
                val nuanced = if (apertureAtShot > 0f) {
                    // r81：照搬 Photon 的 guided-filter 深度虚化（MiDaS 深度 + JBU + PSF），
                    // 替掉自写的径向 boxBlur。失败一律回退原图，绝不因虚化丢片。
                    val srcBmp = runCatching {
                        android.graphics.BitmapFactory.decodeByteArray(graded, 0, graded.size)
                    }.getOrNull()
                    if (srcBmp == null) graded else {
                        val fn = focusNorm.value
                        val outBmp = try {
                            bokehProcessor.applyHighQualityBokeh(
                                photoId = "shot_$shotTs", originalImage = srcBmp,
                                focusX = fn.first, focusY = fn.second, aperture = apertureAtShot,
                            )
                        } catch (t: Throwable) {
                            android.util.Log.e("SpektraDiag", "bokeh failed: ${t.javaClass.simpleName} ${t.message}")
                            null
                        }
                        val result = if (outBmp != null && outBmp !== srcBmp) {
                            runCatching {
                                val bos = java.io.ByteArrayOutputStream()
                                val ok = outBmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, bos)
                                outBmp.recycle()
                                if (ok) bos.toByteArray() else null
                            }.getOrNull()
                        } else null
                        srcBmp.recycle()
                        result ?: graded
                    }
                } else graded
                val enc = encodeNegative(ctx, nuanced, cfg.heif)
                if (enc == null) {
                    gl.post { err = "原片写入失败，请检查存储空间" }
                    return@launch
                }
                val (data, ext) = enc
                val ts = shotTs

                // 装卷：手上有没拍满的就接着用，全拍满了就当场开新卷
                val roll = withContext(Dispatchers.Main) {
                    val r = rolls.lastOrNull { !it.full }
                    if (r != null) r else {
                        val (list, fresh) = RollStore.newRoll(ctx, rolls,
                            pendingRollFilm ?: film, pendingRollPrint ?: print, cfg.rollLen)
                        rolls = list
                        fresh
                    }
                }

                val (w, h) = negativeSize(data) ?: (0 to 0)
                var outData = data
                if (cfg.livePhoto && !cfg.heif) {
                    val frames = synchronized(liveLock) { liveFrames.toList() }
                    if (frames.size >= 4) {
                        val mp4 = LiveCapture.encode(frames)
                        if (mp4 != null) {
                            val stillUs = frames.size / 2 * 66_666
                            outData = LiveMovie.attachJpegWithMp4(data, mp4, w, h, stillUs)
                        }
                    }
                }
                val file = File(RollStore.dirOf(ctx, roll.id), "f_$ts.$ext")
                val wrote = runCatching { file.writeBytes(outData) }.isSuccess
                if (!wrote) {
                    gl.post { err = "底片写入失败，请检查存储空间" }
                    return@launch
                }
                // 系统相册另存一份（可选）：卷是工作副本，相册是用户自己的照片
                if (cfg.saveGallery) mirrorToGallery(ctx, outData, ext, ts)
                // RAW 可能比 JPEG 先落地：暂存区里已经有这一枪的 DNG，就趁现在
                // 把它挪进这一卷的目录，并写进帧里 —— 两者必须同卷同名同 ts。
                val rawName = File(ctx.filesDir, "rolls/_raw/f_$ts.dng").let { src ->
                    if (!src.exists()) null else {
                        val dst = File(RollStore.dirOf(ctx, roll.id), src.name)
                        if (runCatching { src.renameTo(dst) }.getOrDefault(false)) dst.name else null
                    }
                }
                // r82.1：16-bit JXL 原始底片（YUV native 出图）同样挪进这一卷。
                // 它比 JPEG 晚落地时由 cam.onRaw16 归位；这里先尝试挪已存在的。
                val raw16Name = File(ctx.filesDir, "rolls/_raw16/f_$ts.jxl").let { src ->
                    if (!src.exists()) null else {
                        val dst = File(RollStore.dirOf(ctx, roll.id), src.name)
                        if (runCatching { src.renameTo(dst) }.getOrDefault(false)) dst.name else null
                    }
                }
                val frame = RollFrame(
                    id = "f_$ts", file = file.name, ts = ts, w = w, h = h,
                    iso = isoAtShot, shutterNs = shutterAtShot, ev = evAtShot,
                    raw = rawName,
                    raw16 = raw16Name,
                    // 只有临时覆盖了才逐张记录；跟随卷的留 null，冲洗时回退到卷的胶片
                    film = if (overrideAtShot) filmAtShot else null,
                    print = if (overrideAtShot) printAtShot else null,
                )
                withContext(Dispatchers.Main) {
                    rolls = RollStore.append(ctx, rolls, roll.id, frame)
                    // "仅下一张"模式：拍完就清除覆盖，取景器回到本卷胶片
                    if (overrideOnce) {
                        overrideFilm = null; overridePrint = null; overrideOnce = false
                    }
                    Diagnostics.log("roll", "进卷 ${roll.name} ${roll.count + 1}/${roll.capacity} ${w}x$h ${filmAtShot}")
                    // 拍满这一卷：明说一句，而不是让底缘的计数悄悄跳回 00
                    if (roll.count + 1 >= roll.capacity) {
                        err = "本卷已拍满（${roll.capacity} 张），已存入胶卷柜"
                    }
                }
            }
        }
        cam.onError = { msg -> gl.post { err = msg } }

        // RAW 落盘。DNG 常常比 JPEG 晚几百毫秒；先写进 rolls/_raw 暂存，
        // 等对应的帧进卷后再挪进那一卷的目录（文件名沿用同一个 ts）。
        cam.onDng = { dng, ts ->
            saveScope.launch {
                val staging = File(ctx.filesDir, "rolls/_raw").apply { mkdirs() }
                val f = File(staging, "f_$ts.dng")
                val ok = runCatching { f.writeBytes(dng) }.isSuccess
                // 同时给相册一份 —— 这一份才是用户真正能"导出"到的 RAW。
                if (ok) mirrorRaw(ctx, dng, ts)
                withContext(Dispatchers.Main) {
                    if (!ok) {
                        err = "RAW 写入失败，请检查存储空间"
                        return@withContext
                    }
                    val r = rolls.firstOrNull { roll -> roll.frames.any { it.id == "f_$ts" } }
                    if (r == null) return@withContext   // JPEG 还没完成，交给它那边归位
                    val dst = File(RollStore.dirOf(ctx, r.id), f.name)
                    if (runCatching { f.renameTo(dst) }.getOrDefault(false)) {
                        rolls = RollStore.attachRaw(ctx, rolls, "f_$ts", dst.name)
                    }
                }
            }
        }

        // r82.1：16-bit JXL 原始底片落盘回调（YUV native 出图产物）。
        // 文件已由 CamEngine 写到 rolls/_raw16，这里只负责归位到对应的卷。
        cam.onRaw16 = { path, ts ->
            saveScope.launch {
                val src = java.io.File(path)
                withContext(Dispatchers.Main) {
                    val r = rolls.firstOrNull { roll -> roll.frames.any { it.id == "f_$ts" } }
                    if (r == null || !src.exists()) return@withContext  // JPEG 还没进卷，交给它那边归位
                    val dst = java.io.File(RollStore.dirOf(ctx, r.id), src.name)
                    if (runCatching { src.renameTo(dst) }.getOrDefault(false)) {
                        rolls = RollStore.attachRaw16(ctx, rolls, "f_$ts", dst.name)
                    }
                }
            }
        }

        onDispose {
            cam.onScan = null
            cam.onCaps = null
            cam.onPreviewSize = null
            cam.onCaptureSize = null
            cam.onReady = null
            cam.onFirstFrame = null
            cam.onReading = null
            cam.onJpeg = null
            cam.onDng = null
            cam.onRaw16 = null
            cam.onError = null
            gl.onHighlightPoint = null
            cam.onFrameProbe = null
            cam.onLockLost = null
            cam.onBurstCount = null
            gl.onSurfaceReady = null
        }
    }

    // 切到后台就关相机：既省电，也避免别的应用打不开相机
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> cam.stop()
                androidx.lifecycle.Lifecycle.Event.ON_RESUME ->
                    gl.previewSurface()?.let { cam.start(it) }
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    // ---------------------------------------------------------------- 姿态
    //
    // 轮询而不是只算一次：进相机时刚把 Activity 锁成横屏，窗口还没重排，
    // display.rotation 仍是上一个姿态。只算一次就会把"横着拿"的取景器按竖屏几何摆。
    //
    // 但只信 `display.rotation` 也不行：相机页是**锁死方向**的，不少 ROM 在这种
    // 窗口里报的是"窗口请求的方向"（横屏窗口 → 0），于是"机身横着、屏幕说竖着"，
    // 算出来的角度差 90° —— 用户看到的就是"整幅画面侧躺"。重力传感器不会撒谎，
    // 两者的矛盾由 DevicePosture 判掉。
    DisposableEffect(Unit) {
        DevicePosture.watch(view.context)
        onDispose { DevicePosture.stop() }
    }
    LaunchedEffect(
        config.orientation, lens?.key, cfg.orientRear, cfg.orientFront,
        cfg.mirrorFront, cfg.mirrorPreview,
    ) {
        val l = lens ?: return@LaunchedEffect
        val isFront = l.facing == CameraCharacteristics.LENS_FACING_FRONT
        var last = -1
        while (true) {
            val shown = runCatching {
                view.display?.rotation?.let { (it and 3) * 90 } ?: 0
            }.getOrDefault(0)
            val deg = DevicePosture.resolve(shown)
            if (deg != last) {
                last = deg
                cam.setDisplayRotation(deg)
                // 前后摄各记一份手动校正。共用一份时，为了修前摄拧的 180° 会把
                // 本来正确的后摄也拧歪 —— 用户只能在两台相机之间二选一。
                val cal = if (isFront) cfg.orientFront else cfg.orientRear
                gl.setGeometry(
                    sensorOrientation = l.sensorOrientation,
                    displayRotation = deg,
                    front = isFront,
                    mirror = (isFront && cfg.mirrorFront) xor cfg.mirrorPreview,
                    calibration = if (cal < 0) 0 else cal,
                )
            }
            delay(280)
        }
    }
    LaunchedEffect(cfg.photoRot) { cam.photoRotationOffset = cfg.photoRot }

    // 取景外观：查找表 + 质感。
    //
    // 机身里**不再选胶片/相纸** —— 那件事在主界面做完（拍完总要到那里冲洗、调
    // 影调），在相机里再放一份入口只会让人重复操作两次。这里只跟着**当前这一卷**
    // 的胶片走：装的是哪支，取景器里就是哪支的样子。
    LaunchedEffect(
        activeFilm, activePrint, cfg.look, cfg.mix, cfg.grain, cfg.halation, cfg.glow, cfg.vignette,
        cfg.previewFilter, previewEngine,
    ) {
        // 总闸关掉 = 直通。四项质感也要一起归零 —— 只把查找表关掉、光晕和暗角还在，
        // 画面依旧是"带滤镜"的样子（这正是用户说的"好像带了滤镜"）。查找表仍然上传：
        // 开关拨回来时立刻就能看到效果，不用等重烘焙。
        val gate = if (cfg.previewFilter) 1f else 0f
        // r171.4 方案1：质感强度随胶片走 —— Tri-X 颗粒更粗、Ektachrome 几乎无颗粒、
        // CineStill 光晕更强。配方是乘在用户滑杆上的，不会盖掉用户设置。
        val tex = LookRecipe.forFilm(activeFilm)
        gl.setLook(
            cfg.mix * gate,
            // r171.6：档2「贴近冲洗」把颗粒/光晕再加强一档，对齐成片的空间效果。
            (cfg.grain * tex.grain * (if (previewEngine == 1) 1.8f else 1f)).coerceAtMost(0.2f) * gate,
            (cfg.halation * tex.halation * (if (previewEngine == 1) 1.4f else 1f)).coerceAtMost(1f) * gate,
            (cfg.glow * tex.glow * (if (previewEngine == 1) 1.3f else 1f)).coerceAtMost(1f) * gate,
            (cfg.vignette * tex.vignette).coerceAtMost(1f) * gate,
            // DIR couplers 已烘进 LUT，shader 的近似加成要收回来避免双重饱和。
            if (previewEngine == 1) tex.couplers * 0.25f else tex.couplers * 0.6f,
            rich = if (previewEngine == 1) 1f else 0f,
        )
        val cached = withContext(Dispatchers.Default) { CamLut.cached(ctx, activeFilm, activePrint, cfg.look) }
        captureLut = cached
        if (cached != null) {
            gl.setLut(cached)
        } else if (engine != null) {
            val baked = withContext(Dispatchers.Default) {
                runCatching { CamLut.bake(engine, activeFilm, activePrint, cfg.look) }.getOrNull()
            }
            if (baked != null) {
                CamLut.save(ctx, activeFilm, activePrint, cfg.look, baked)
                gl.setLut(baked)
            } else {
                gl.setLut(CamLut.identity())
            }
        } else {
            gl.setLut(CamLut.identity())
        }
    }

    LaunchedEffect(cfg.aspect, cfg.maxMp) { cam.setAspect(cfg.aspect, cfg.maxMp) }
    LaunchedEffect(cfg.quality) { cam.setQuality(cfg.quality) }
    LaunchedEffect(cfg.engineFit) { cam.setEngineFit(cfg.engineFit) }
    LaunchedEffect(cfg.raw) { cam.setRaw(cfg.raw) }
    LaunchedEffect(cfg.teleSmooth) { cam.setTeleSmooth(cfg.teleSmooth) }
    LaunchedEffect(flash) { cam.setFlash(flash) }
    LaunchedEffect(meterMode) { cam.setMeterMode(meterMode) }
    LaunchedEffect(cfg.saveGps) {
        if (cfg.saveGps && lastLocation == null) {
            locLauncher.launch(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }
    LaunchedEffect(cfg.livePhoto) {
        while (cfg.livePhoto) {
            gl.capture { bmp ->
                if (bmp != null) {
                    val small = android.graphics.Bitmap.createScaledBitmap(bmp, 320, 240, true)
                    synchronized(liveLock) {
                        liveFrames += small
                        while (liveFrames.size > 24) {
                            liveFrames.removeAt(0).recycle()
                        }
                    }
                }
            }
            delay(80)
        }
    }
    LaunchedEffect(focusPeak) { gl.setFocusPeaking(focusPeak) }
    LaunchedEffect(dcpSelected) {
        val p = dcpProfiles.firstOrNull { it.name == dcpSelected }
        gl.setDcpMatrix(p?.let { Dcp.renderMatrix(it, 6500f) })
    }
    LaunchedEffect(Unit) {
        gl.onHighlightPoint = { x, y ->
            focusNorm.value = x to y
            cam.setHighlightPoint(x, y)
        }
    }

    // 直方图：每 550 ms 抓一次离屏小图，读完就停在最新一帧
    LaunchedEffect(Unit) {
        while (true) {
            gl.histogram { bins -> hist = bins }
            delay(550)
        }
    }

    LaunchedEffect(shutterBeat) {
        if (shutterBeat == 0) return@LaunchedEffect
        runCatching {
            shutterAnim.stop()
            shutterAnim.snapTo(0f)
            // 合闸 140ms → 全闭停 35ms（一片全黑）→ 开闸 210ms。
            // 三段都不能省：没有中间那一停，合与开连成一帧，看上去只是"闪了一下"；
            // 开闸比合闸慢一点，是金属叶片回位的真实比例。
            shutterAnim.animateTo(1f, tween(140, easing = LinearEasing))
            delay(35)
            shutterAnim.animateTo(0f, tween(210, easing = LinearOutSlowInEasing))
        }
    }
    LaunchedEffect(frozenFade, frozenAlpha) {
        if (frozenFade < 0.01f && frozenAlpha < 0.01f) frozen = null
    }
    LaunchedEffect(switching) {
        if (!switching) return@LaunchedEffect
        delay(1800)
        switching = false
        frozenAlpha = 0f
    }
    LaunchedEffect(evBadge) {
        if (evBadge > 0) { delay(1000); evBadge = 0 }
    }
    // 换档提示自己走：1.5 秒。钥匙是 noticeSeq，所以连拨同一档也会重新计时。
    LaunchedEffect(noticeSeq) {
        if (noticeSeq > 0) { delay(1500); notice = null }
    }
    LaunchedEffect(hint) {
        if (hint) {
            delay(6000)
            hint = false
            ctx.getSharedPreferences("cam_prefs", Context.MODE_PRIVATE)
                .edit().putBoolean("hintDone", true).apply()
        }
    }
    LaunchedEffect(focusRing) {
        if (focusRing == null) return@LaunchedEffect
        delay(1100)
        focusRing = null
    }

    // ---------------------------------------------------------------- 动作
    /** 计算摄影开启时，快门改发一串连拍帧，由 onJpeg 汇总成一张。 */
    fun fireShutter() {
        if (cfg.stackMode != Computational.OFF) cam.startBurst(cfg.stackCount)
        else cam.takePicture()
    }

    fun shoot() {
        if (!granted || countdown > 0 || switching) return
        if (cfg.timer > 0) {
            scope.launch {
                countdown = cfg.timer
                while (countdown > 0) {
                    Feel.beep(ctx, strong = countdown == 1)
                    delay(1000)
                    countdown -= 1
                }
                pulseShutter()
                fireShutter()
            }
            return
        }
        pulseShutter()
        fireShutter()
    }

    /**
     * 切到这一面的某一颗镜头。
     *
     * 两个和上一版不同的地方，都是"点了没反应"的直接来源：
     *
     *  1. **判重看 key，不看下标**。下标会被 `onScan` 复位、会被换面打乱，一旦它
     *     和真实镜头对不上，"已经在这颗镜头上"的判断就会把一次真实的点击吃掉。
     *  2. **切换不等快照**。以前整段切换都写在 `gl.snapshot {}` 的回调里 —— GL 线程
     *     忙一帧（正好是换镜头那几百毫秒）回调就迟迟不来，表现就是点了没反应。
     *     现在先发起快照、立刻切换；GL 纹理里还留着上一帧，冻结的仍然是切之前那张。
     */
    fun pickAnchor(target: Lens) {
        if (target.key == lens?.key && zoom <= 1.02f) {
            // 已经在这颗镜头上、也没变焦：给一下手感，不做静默返回。
            Feel.tap(ctx)
            return
        }
        val idx = anchorList.indexOfFirst { it.key == target.key }
        Diagnostics.log(
            "cam",
            "切焦段请求 → ${target.summary}" +
                "（当前=${lens?.summary ?: "—"} 下标=$idx/共${anchorList.size} 变焦=${"%.2f".format(zoom)}）",
        )
        aeLocked = false
        cam.setLock(false)
        Feel.detent(ctx)
        switching = true
        switchGuardUntil = android.os.SystemClock.uptimeMillis() + 550
        anchorIdx = idx
        zoom = 1f
        cam.setZoom(1f)
        // 先发起抓帧（GL 线程立刻把**当前这一帧**读出来），但**不等它** ——
        // 切换本身马上发生。以前整段切换都写在回调里，GL 线程忙一帧就变成
        // "点了没反应"；而 GL 纹理里始终留着上一帧，就算晚一帧抓到的也不是黑帧。
        gl.snapshot { bmp -> if (bmp != null) { frozen = bmp; frozenAlpha = 1f } }
        cam.selectLens(target)
    }

    // 换镜头的冷却期过了，把排队的那一颗补上（r148）。
    LaunchedEffect(switching, pendingAnchor, switchGuardUntil) {
        val p = pendingAnchor
        if (p < 0) return@LaunchedEffect
        delay(560)
        pendingAnchor = -1
        if (p in anchorList.indices && anchorList[p].key != lens?.key) {
            pickAnchor(anchorList[p])
        }
    }

    fun pushManualExposure() = cam.setManualExposure(manualShutter || manualIso, iso, shutterNs)

    /**
     * 从**全机镜头表**里选一颗（可以跨朝向）。
     *
     * 与 [pickAnchor] 的区别：那个只在"当前这一面的焦段胶囊"里横移，这个是镜头页里
     * 点某一颗 —— 目标可能属于另一面，所以朝向、焦段下标、变焦要一起复位。
     */
    fun pickLens(target: Lens) {
        if (target.key == lens?.key) { Feel.tap(ctx); return }
        aeLocked = false
        cam.setLock(false)
        Feel.detent(ctx)
        switching = true
        // 下标交给 curIdx 的 key 反查：换面之后 anchorList 整张表都变了，
        // 现在算出来的下标到下一帧就是错的。
        anchorIdx = -1
        zoom = 1f
        cam.setZoom(1f)
        gl.snapshot { bmp -> if (bmp != null) { frozen = bmp; frozenAlpha = 1f } }
        cam.selectLens(target)
        facing = target.facing
        Diagnostics.log("cam", "选镜头 → ${target.summary}")
    }

    fun stepEv(d: Int) {
        val range = caps?.evRange ?: (-6..6)
        val perStop = (1f / (caps?.evStep ?: (1f / 3f))).roundToInt().coerceAtLeast(1)
        val next = (ev + d * perStop).coerceIn(range.first, range.last)
        if (next == ev) return
        ev = next
        cam.setEv(ev)
        evBadge++
        Feel.detent(ctx)
    }

    DisposableEffect(cfg.volumeKeyAction) {
        CameraKeys.onVolume = { code ->
            when (cfg.volumeKeyAction) {
                1 -> { shoot(); true }
                2 -> { stepEv(if (code == android.view.KeyEvent.KEYCODE_VOLUME_UP) 1 else -1); true }
                3 -> {
                    val next = (zoom * (if (code == android.view.KeyEvent.KEYCODE_VOLUME_UP) 1.2f else 1f / 1.2f))
                        .coerceIn(1f, caps?.maxZoom ?: 8f)
                    zoom = next; cam.setZoom(next); true
                }
                else -> false
            }
        }
        onDispose { CameraKeys.onVolume = null }
    }

    /**
     * 闪光换档的**唯一入口**。
     *
     * 以前这里还有一个 `cycleFlash()`，和推子里的 `when` 各写一套 —— 两处都是
     * "OFF → AUTO → ON → OFF"，改一处忘一处就会对不上（这一版就是漏了提示）。
     * 现在只有这一个函数改 `flash`，档位名也只在这里写一次。
     */
    fun setFlashMode(m: Int) {
        if (!flashReady) {
            err = "当前镜头不支持闪光灯"
            Feel.tap(ctx)
            return
        }
        if (m == flash) { Feel.tap(ctx); return }
        flash = m
        Feel.toggle(ctx)
        // 露一下就走的确认：位置在画面下缘（和原来那句"强制闪光"同一处），
        // 1.5 s 自动消失，不再常驻。
        notify(
            when (m) {
                CamFlash.ON -> "强制闪光"
                CamFlash.AUTO -> "自动闪光"
                else -> "闪光关闭"
            },
        )
    }

    /**
     * 专业模式某一根轮子拧到第 i 档时发生什么（0=ISO 1=快门 2=EV 3=对焦）。
     *
     * ISO / 快门 / 对焦的第 0 档统一是"放手回自动"，不是把值设成一个假的极小值 ——
     * 手动只能进不能出，是更早那版最招人烦的一处。
     *
     * [which] 是显式传进来的：一列里每根轮子各管一项，不能再靠一个全局的
     * "当前选中项"去反推（那样拖动别的行会改到上一行的参数）。
     */
    fun applyProParam(which: Int, i: Int) {
        when (which) {
            0 -> if (i <= 0) {
                if (manualIso) { manualIso = false; pushManualExposure() }
            } else {
                val v = isoStops.getOrNull(i - 1) ?: return
                if (v != iso || !manualIso) {
                    iso = v
                    manualIso = true
                    pushManualExposure()
                }
            }

            1 -> if (i <= 0) {
                if (manualShutter) { manualShutter = false; pushManualExposure() }
            } else {
                val v = shutterStops.getOrNull(i - 1) ?: return
                shutterNs = v.toLong()
                manualShutter = true
                pushManualExposure()
            }

            2 -> evStops.getOrNull(i)?.let { v -> ev = v; cam.setEv(v) }

            else -> if (i <= 0) {
                if (manualFocus) { manualFocus = false; cam.setManualFocus(false, diopter) }
            } else {
                val v = focusStops.getOrNull(i - 1) ?: return
                diopter = v
                manualFocus = true
                cam.setManualFocus(true, v)
            }
        }
    }

    fun flipFacing() {
        frozenAlpha = 0f
        zoom = 1f
        aeLocked = false
        cam.setLock(false)
        cam.switchFacing()
        Feel.toggle(ctx)
    }

    fun cycleAspect() {
        val order = listOf(4f / 3f, 1f, 16f / 9f)
        val i = order.indexOfFirst { abs(it - cfg.aspect) < 0.02f }
        cfg.aspect = order[((if (i < 0) 0 else i) + 1) % order.size]
        Feel.tap(ctx)
    }

    fun cycleTimer() {
        timer = when (timer) {
            0 -> 3
            3 -> 10
            else -> 0
        }
        cfg.timer = timer
        Feel.detent(ctx)
    }

    // ---------------------------------------------------------------- 读数
    val liveShutter = (reading?.shutterNs?.takeIf { !manualShutter } ?: shutterNs)
    val liveIso = (reading?.iso?.takeIf { !manualIso } ?: iso)
    val liveFocus = (reading?.diopter?.takeIf { !manualFocus } ?: diopter)
    val evText = CamRulerSpec.evLabel(ev.toFloat(), caps?.evStep ?: (1f / 3f))
    val filmLabel = FILM_VARIANTS.firstOrNull { it.id == activeFilm }?.label ?: activeFilm
    val zoomRatio = ((lens?.intrinsicZoom ?: baseZoom) / baseZoom * zoom).coerceAtLeast(0.1f)
    val zoomText = CamOpticsLabels.zoomLabel(zoomRatio)

    // ---------------------------------------------------------------- 专业模式四根轮
    //
    // 顺序按"常用 → 少用"排：感光度、快门、曝光补偿、对焦。白平衡不在这里 ——
    // 它是**选模式**，做成了顶边那颗圆键（见左栏顶边）。
    // 每一项的读数和轮子读的是同一份状态，不会出现"轮子转了、字没动"。
    //
    // 轮面上的刻字要短：四根轮子挤在 100 来 dp 宽的一列里，"1/1250" 这种长串横向
    // 排不下（柱面上的字是侧着印的，长度直接吃高度）。相机厂本来就印 "125"，
    // 秒级加个 s 作区分，不会和 1/125 混。
    val shutterTick = remember(shutterStops) {
        listOf("A") + shutterStops.map { ns ->
            val v = ns.toLong()
            if (v >= 1_000_000_000L) {
                val sec = v / 1_000_000_000.0
                if (abs(sec - sec.roundToInt()) < 0.05) "${sec.roundToInt()}s"
                else String.format(java.util.Locale.US, "%.1fs", sec)
            } else {
                (1_000_000_000.0 / v).roundToInt().toString()
            }
        }
    }
    val focusTick = remember(focusLabels) { focusLabels.map { it.replace(" ", "") } }
    val proRows = listOf(
        ProRow("ISO", isoLabels, isoIdx, manualIso),
        ProRow("S", shutterTick, shutterIdx, manualShutter),
        ProRow("EV", evLabels, evIdx, ev != 0),
        ProRow("F", focusTick, focusIdx, manualFocus),
    )

    val toast = when {
        !granted -> "等待相机权限"
        lens == null -> "识别镜头…"
        cam.isDegraded -> "裁切放大 · 非原生镜头"
        aeLocked -> "AE / AF 已锁定"
        // 闪光**不在这里**：它是一个"拨一下就换"的档位，不是持续状态。以前它挂在
        // 这条常驻提示里，开着闪光就永远压在画面下缘不动 —— 用户要的是换档时
        // 露一下就走。它现在走下面那条 `notice`（1.5 s 自消），和它是同一个位置。
        timer > 0 -> "定时 ${timer}s"
        switching -> "换镜头…"
        else -> null
    }

    // 返回键先关最上面那一层（大图 → 卷内 → 卷柜 → 页面 → 相机），而不是直接退出
    DvBackHandler(enabled = page != CamPage.Camera) {
        when {
            page == CamPage.RollDetail -> { rollOpen = null; page = CamPage.Rolls }
            page == CamPage.Rolls -> page = CamPage.Camera
            else -> page = CamPage.Camera
        }
    }

    // ---------------------------------------------------------------- 整机
    //
    // [r138] 竖屏取景台。上一版整块屏幕是一台横着拿的塑料小相机；照参考图换过来
    // 之后版面只剩三层：**顶条**（退出 / 卷张数 / 皮肤 / 更多）、**取景卡**（圆角、
    // 双层投影、卡上压着曝光读数与快门选择器）、**操作台**（四排：画幅与白平衡、
    // 两根刻度轨、三颗圆键、底部分段）。
    //
    // 皮肤不是把颜色反过来：浅色靠投影分层，深色靠描边分层 —— 深色底上加阴影
    // 只会糊成一团黑。这条规矩写在 CamLook 里，全部零件共用一份。
    val prefs = remember {
        ctx.getSharedPreferences("cam_prefs", Context.MODE_PRIVATE)
    }
    var night by remember { mutableStateOf(prefs.getBoolean("nightSkin", true)) }
    LaunchedEffect(night) { prefs.edit().putBoolean("nightSkin", night).apply() }
    /** 操作台第二排的两根轨在量什么：0 焦距+EV 1 ISO+快门 2 画幅+对焦。 */
    var deckMode by remember { mutableIntStateOf(0) }
    /**
     * 取景卡上的读数是否展开。r155：默认**收起** —— 取景器是给人看画面的，
     * 四参数仪表盘展开时压掉画面顶部一大块，暗光下那块半透明玻璃和黑画面糊成
     * 一片，用户第一眼看到的不是取景而是仪表。收起态只留一条薄片，想要精确
     * 读数点一下即展开（偏好照旧记住）。
     */
    // r155.1：换 key 是为了让老用户也吃到"默认收起"——旧的 hudOpen=true 偏好
    // 会盖掉新默认值，用 V2 key 让所有人重新从收起态开始（点一下仍可展开并记住）。
    var hudOpen by remember { mutableStateOf(prefs.getBoolean("hudOpenV2", false)) }
    LaunchedEffect(hudOpen) { prefs.edit().putBoolean("hudOpenV2", hudOpen).apply() }
    var menuOpen by remember { mutableStateOf(false) }
    val look = if (night) CamDark else CamLight

    // 等效焦距：1× 的基准毫米数 × 当前界面倍率。参考图上写的是 "50 MM"，
    // 而我们手上只有倍率，毫米数是算出来的 —— 印上去的是真值，不是装饰。
    val baseMm = if (curLensRatio > 0.001f) (lens?.equivMm ?: 26f) / curLensRatio else 26f
    val mmLabels = remember(zoomStops, baseMm) {
        zoomStops.map { (baseMm * it).roundToInt().toString() }
    }
    val apertureText = lens?.apertureText ?: "f/—"
    val shutterText = CamRulerSpec.shutterLabel(liveShutter.toFloat())
    val shAt = shutterStops.indexOfFirst { it >= liveShutter }
        .let { if (it < 0) shutterStops.lastIndex else it }
    val prevShutter = shutterStops.getOrNull(shAt - 1)?.let { CamRulerSpec.shutterLabel(it) }
    val nextShutter = shutterStops.getOrNull(shAt + 1)?.let { CamRulerSpec.shutterLabel(it) }
    val aspectOrder = listOf(4f / 3f, 1f, 16f / 9f, 65f / 24f, 21f / 9f)
    val aspectLabels = listOf("4:3", "1:1", "16:9", "XPAN", "21:9")
    val aspectIdx = aspectOrder.indexOfFirst { abs(it - cfg.aspect) < 0.02f }.coerceAtLeast(0)
    val timerLabels = listOf("关", "3S", "10S")
    val timerIdx = when (timer) { 3 -> 1; 10 -> 2; else -> 0 }
    /** 底部三段的字：直接就是它切出来的那两根轨。 */
    val deckLabels = listOf("焦距·EV", "ISO·快门", "画幅·对焦")

    fun cycleAwb() {
        val n = CamRulerSpec.awbPresets.size
        if (n > 0) {
            val i = CamRulerSpec.awbPresets.indexOfFirst { it.first == awbMode }
            val next = CamRulerSpec.awbPresets[((if (i < 0) -1 else i) + 1) % n]
            awbMode = next.first
            cam.setAwbMode(awbMode)
            Feel.detent(ctx)
        }
    }

    fun cycleFlash() {
        setFlashMode(
            when (flash) {
                CamFlash.OFF -> if (flashReady) CamFlash.AUTO else CamFlash.OFF
                CamFlash.AUTO -> CamFlash.ON
                else -> CamFlash.OFF
            }
        )
    }

    /** 测光模式轮一圈：矩阵 → 中央重点 → 点测光 → 高光优先。 */
    fun cycleMeter() {
        meterMode = (meterMode + 1) % 4
        cam.setMeterMode(meterMode)
        Feel.detent(ctx)
        notify(when (meterMode) {
            1 -> "测光 · 中央重点"
            2 -> "测光 · 点测"
            3 -> "测光 · 高光优先"
            else -> "测光 · 矩阵"
        })
    }

    /** 预览引擎轮一圈：质感LUT → 完整LUT（r171.6 去掉低实用性的逐帧档）。 */
    fun cyclePreviewEngine() {
        previewEngine = (previewEngine + 1) % 2
        Feel.detent(ctx)
        notify(if (previewEngine == 0) "预览 · 质感 LUT（流畅）"
               else "预览 · 完整 LUT（贴近冲洗）")
    }

    /**
     * 归位：把这一屏上所有"手动"的东西一次交回自动。
     *
     * 为什么要它：分段切到「ISO·快门」之后，人会在几根轨之间来回拧，
     * ISO、快门、EV、焦平面、白平衡各自都可能停在手动档。想回到干净的自动，
     * 旧版得把每根轨都滚回第 0 格 —— 五个动作，而且容易漏一个（漏了哪根，
     * 下一张照片就还是手动值，还不一定看得出来）。
     */
    fun resetAll() {
        manualIso = false
        manualShutter = false
        manualFocus = false
        diopter = 0f
        cam.setManualFocus(false, 0f)
        ev = 0
        cam.setEv(0)
        aeLocked = false
        cam.setLock(false)
        awbMode = CaptureRequest.CONTROL_AWB_MODE_AUTO
        cam.setAwbMode(awbMode)
        meterMode = 0
        cam.setMeterMode(0)
        pushManualExposure()
        Feel.toggle(ctx)
        notify("曝光已归位 · 全自动")
    }

    /** 沿快门档走一档。选择器左右两格与"记录"那根轨走的是同一张表。 */
    fun nudgeShutter(dir: Int) {
        val target = shutterStops.getOrNull(if (dir > 0) shAt + 1 else shAt - 1) ?: return
        shutterNs = target.toLong()
        manualShutter = true
        pushManualExposure()
        Feel.detent(ctx)
    }

    /** 焦距轨上滚到某一档：落在另一颗镜头的原生倍率上就真的换那颗。 */
    fun applyZoomStop(i: Int) {
        val target = zoomStops.getOrNull(i) ?: return
        val hit = anchorList.indexOfFirst {
            abs((it.intrinsicZoom / baseZoom) - target) < 0.06f
        }
        if (hit >= 0 && hit != curIdx) {
            // 换镜头要重开会话（几百毫秒）。这期间再点另一颗等于让两次会话打架，
            // 结果可能是最后一次没落上、读数回到默认 —— 所以 550ms 内只认第一次。
            if (android.os.SystemClock.uptimeMillis() < switchGuardUntil) {
                // 换镜头还没落地：**记住最后点的那一颗**，落地后补上。
                // 直接丢掉会让"我明明点了 4.1×"变成没反应；排进队列则是"最后点的生效"。
                pendingAnchor = hit
                anchorIdx = hit     // 读数立刻跟到最后点的那档，不要等落地才动
                return
            }
            pickAnchor(anchorList[hit])
            return
        }
        // 比**这颗镜头的 1×** 还小的档，只能靠换到更广的那颗镜头实现（数字变焦
        // 不允许小于 1，下面的 coerceIn 会把它夹成 1.0 → 死格）。
        // 注意判据是 curLensRatio 而不是 1.0：在超广角上 0.8 就是 1.33×，
        // 是**能到**的 —— 按 1.0 判会把超广角自己那一格也吃掉（r142 的错）。
        if (target < curLensRatio - 0.01f) {
            val wide = anchorList.minByOrNull { it.intrinsicZoom }
            if (wide != null && wide.key != lens?.key) {
                pickAnchor(wide)
                return
            }
            return
        }
        val z = (target / curLensRatio).coerceIn(1f, (caps?.maxZoom ?: 8f).coerceAtLeast(1f))
        if (abs(z - zoom) > 0.005f) {
            zoom = z
            cam.setZoom(z)
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    if (look.dark) listOf(Color(0xFF0B0B0D), Color(0xFF030303))
                    else listOf(Color(0xFFF2F0EA), Color(0xFFE5E1D8))
                )
            )
            // ---- 触控闸门 ----
            //
            // 相机是一层**盖在主界面上**的全屏 Composable。不在这里拦住按下/抬起，
            // 手指就会穿到下面的顶栏、胶片条上去（用户报过"点相机界面会触发主界面"）。
            // 只消费 down / up，**move 一律放行** —— 设置页、卷柜的滚动靠 move，
            // 全吃掉的话要滑很大一截才动。
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        e.changes.forEach { c ->
                            val down = c.pressed && !c.previousPressed
                            if (down || !c.pressed) c.consume()
                        }
                    }
                }
            }
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .displayCutoutPadding()
                // 取景卡与操作台之间不留大缝：这片屏幕读起来是"一块表"，不是四个区。
                .padding(horizontal = 12.dp)
        ) {
            // ================================================ 顶条
            Row(
                Modifier.fillMaxWidth().height(34.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier
                        // [r171.9.96] 在退出动画开始前先撤掉取景 GLSurfaceView：
                        // 否则它的黑色 Surface 会盖在调节界面上约 1 秒才消散。
                        .iosTap(pressDim = 0.4f, haptic = true) { gl.shutdown(); onClose() }
                        .padding(end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProGlyph(ProIcon.Chevron, look.ink2, Modifier.size(15.dp))
                    Spacer(Modifier.width(2.dp))
                    Text(
                        "退出", color = look.ink2, fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                // 这一卷拍到第几张。点它进卷柜 —— 机身上不再有第二处显示张数。
                Row(
                    Modifier
                        .iosTap(pressDim = 0.4f, haptic = true) { page = CamPage.Rolls }
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        (curRoll?.count ?: 0).toString().padStart(2, '0') + "/" +
                            (curRoll?.capacity ?: cfg.rollLen),
                        color = if ((curRoll?.count ?: 0) > 0) look.ink2 else look.ink3,
                        fontSize = 10.sp, fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = Dv.TABULAR),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("ROLL", color = look.ink3, fontSize = 7.sp, letterSpacing = 0.8.sp)
                }
                Spacer(Modifier.weight(1f))
                // 测光模式（r142）：从取景卡上那颗大按钮挪到顶栏，做成和归位/皮肤
                // 同尺寸的小图标。矩阵=中性、中央/点测=琥珀。点一下轮一档。
                Box(
                    Modifier.size(30.dp)
                        .camTopMark(meterMode != 0, look.amber)
                        .iosTap(pressScale = 0.9f, haptic = true) {
                            cycleMeter()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    ProGlyph(
                        ProIcon.Meter,
                        if (meterMode == 0) look.ink2 else look.amber,
                        Modifier.size(16.dp),
                    )
                }
                // r171.4：预览引擎切换。和测光同级 —— 它决定"取景器里看到什么"，
                // 是拍照前最常改的一档。三档轮转：质感LUT / 完整LUT / 逐帧引擎。
                Box(
                    Modifier.size(30.dp)
                        .camTopMark(previewEngine != 0, look.amber)
                        .iosTap(pressScale = 0.9f, haptic = true) {
                            cyclePreviewEngine()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    ProGlyph(
                        ProIcon.Film,
                        if (previewEngine == 0) look.ink2 else look.amber,
                        Modifier.size(16.dp),
                    )
                }
                // 手动对焦峰值：辅助工具，默认关；开时用雾青高亮合焦边缘。
                Box(
                    Modifier.size(30.dp)
                        .camTopMark(focusPeak, Dv.secondary)
                        .iosTap(pressScale = 0.9f, haptic = true) {
                            focusPeak = !focusPeak
                            notify(if (focusPeak) "对焦峰值 · 开" else "对焦峰值 · 关")
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    ProGlyph(
                        ProIcon.FocusPeak,
                        if (focusPeak) Dv.secondary else look.ink2,
                        Modifier.size(16.dp),
                    )
                }
                // [r171.9.90] 取景辅助与卷/复位两组之间补一道 1px 竖刻线，
                // 让顶栏七枚图标的分组一眼可读。
                Spacer(Modifier.width(4.dp))
                Box(Modifier.width(1.dp).height(14.dp).background(look.edge))
                Spacer(Modifier.width(4.dp))
                // 胶卷柜（r158）：从 ··· 二级菜单提到顶栏。拍完一张想看这一卷时，
                // 不该再点三个点去翻菜单 —— 它是拍完照的第一反应，和测光同级。
                Box(
                    Modifier.size(30.dp)
                        .camTopMark(rolls.isNotEmpty(), look.amber)
                        .iosTap(pressScale = 0.9f, haptic = true) {
                            page = CamPage.Rolls
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    ProGlyph(
                        ProIcon.Rolls,
                        if (rolls.isNotEmpty()) look.amber else look.ink2,
                        Modifier.size(16.dp),
                    )
                }
                // 归位（r139）：只要有一项停在手动，这颗就是琥珀的；点一下全部回自动。
                // 放在顶栏而不是菜单里 —— 它是"发现自己调乱了"时的第一反应，
                // 不该藏在两级菜单后面。
                val anyManual = manualIso || manualShutter || manualFocus || ev != 0 || aeLocked ||
                    awbMode != CaptureRequest.CONTROL_AWB_MODE_AUTO || meterMode != 0
                Box(
                    Modifier.size(30.dp)
                        .camTopMark(anyManual, look.amber)
                        .iosTap(
                            pressScale = 0.9f, haptic = true,
                            onClick = { resetAll() },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    ProGlyph(
                        ProIcon.Reset,
                        if (anyManual) look.amber else look.ink3,
                        Modifier.size(16.dp),
                    )
                }
                // 皮肤：太阳 / 月亮。切换只改色，不改版。
                // [r171.9.92] 加 1px 发丝环，让「日光环」在日光皮肤下与相邻顶栏钮
                // 有同等边界可读性；图标继续表达当前皮肤（日光=太阳、夜色=月亮）。
                Box(
                    Modifier.size(30.dp)
                        .clip(CircleShape)
                        .border(1.dp, if (look.dark) Color(0x26FFFFFF) else Color(0x2E9B9282), CircleShape)
                        .iosTap(pressScale = 0.9f, haptic = true) { night = !night },
                    contentAlignment = Alignment.Center,
                ) {
                    ProGlyph(
                        if (night) ProIcon.Moon else ProIcon.Sun,
                        look.ink2, Modifier.size(16.dp),
                    )
                }
                Box(
                    Modifier.size(30.dp)
                        .camTopMark(menuOpen, look.amber)
                        .iosTap(pressScale = 0.9f, haptic = true) { menuOpen = !menuOpen },
                    contentAlignment = Alignment.Center,
                ) {
                    ProGlyph(ProIcon.More, if (menuOpen) look.amber else look.ink2, Modifier.size(16.dp))
                }
            }

            Spacer(Modifier.height(6.dp))

            // ================================================ 取景卡
            //
            // [r139] 取景卡的**宽高比跟着画幅走**。之前这张卡永远是同一块 4:3 的
            // 竖长方形，切到 1:1 或 16:9 时卡没动、画面被裁 —— 用户看到的取景
            // 范围和拍出来的画幅对不上，"换画幅"就只剩一个数字在变。
            //
            // 竖持时画幅的宽高比是 `1 : aspect`，所以卡高 = 卡宽 × aspect。
            // 16:9 竖过来比 4:3 高一截，放不下就先压宽度 —— 卡片永远落在操作台
            // 上沿之内，不会把按钮顶掉。比例本身用弹簧过渡，换画幅是一段"拉长 /
            // 收短"，不是啪地跳一下。
            BoxWithConstraints(
                Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                val ratio by animateFloatAsState(
                    targetValue = cfg.aspect.coerceIn(0.5f, 2.5f),
                    animationSpec = Motion.settle(),
                    label = "finderAspect",
                )
                val cardH = minOf(maxHeight, maxWidth * ratio)
                val cardW = (cardH / ratio).coerceAtMost(maxWidth)
                CamFinder(
                    look,
                    Modifier.width(cardW).height(cardH),
                ) {
                AndroidView(
                    factory = { gl },
                    modifier = Modifier
                        .fillMaxSize()
                        // r164：取景卡四个独立 pointerInput（点击对焦 / 双指缩放 /
                        // 上下拖曝光 / 手动对焦拖）合并成**一个 awaitEachGesture**。
                        // 之前四个 detector 叠在同一节点上互抢 down —— 双指按下时
                        // tap 或 verticalDrag 先消费，缩放就收不到完整手势，这正是
                        // "不跟手、有时失效"的根因（和刻度轨踩过的坑同一个）。
                        .pointerInput(Unit) {
                            val slop = 8.dp.toPx()
                            val evStep = 44.dp.toPx()
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val pointers = mutableMapOf<androidx.compose.ui.input.pointer.PointerId, androidx.compose.ui.geometry.Offset>(
                                    down.id to down.position)
                                var lastDist = 0f
                                var isZoom = false
                                var liveZoom = zoomNow.value
                                var acc = 0f
                                var lastY = down.position.y
                                var totalMove = 0f
                                var longFired = false
                                val downAt = android.os.SystemClock.uptimeMillis()
                                val maxDip = caps?.minFocusDiopter ?: 0f
                                val mfNow = manualFocus
                                val lockedNow = aeLocked

                                while (true) {
                                    // Initial pass：在别人消费之前先拿到，避免双指
                                    // 事件被上级容器/相邻 detector 吃掉导致"有时失效"。
                                    val ev = awaitPointerEvent(
                                        androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                    // 同步当前所有触点
                                    ev.changes.forEach { c ->
                                        if (c.pressed) pointers[c.id] = c.position
                                        else pointers.remove(c.id)
                                    }
                                    val alive = ev.changes.any { it.pressed }
                                    when {
                                        pointers.size >= 2 -> {
                                            // ---- 双指：缩放（按两指间距比例）
                                            val it = pointers.values.toList()
                                            val dist = kotlin.math.hypot(
                                                it[0].x - it[1].x, it[0].y - it[1].y)
                                            if (lastDist > 0f && dist > 0f) {
                                                val ratio = dist / lastDist
                                                if (ratio.isFinite() && abs(ratio - 1f) > 0.0005f) {
                                                    val cap = maxZoomNow.coerceAtLeast(1f)
                                                    liveZoom = (liveZoom * ratio).coerceIn(1f, cap)
                                                    zoom = liveZoom
                                                    cam.setZoom(liveZoom)
                                                    zoomBadge = CamOpticsLabels.zoomLabel(liveZoom)
                                                }
                                            }
                                            lastDist = dist
                                            isZoom = true
                                        }
                                        pointers.size == 1 && isZoom -> {
                                            // 一指抬起、缩放结束：重置基准，本手势不再判点击
                                            lastDist = 0f
                                        }
                                        pointers.size == 1 -> {
                                            // ---- 单指：拖动（曝光 / 手动对焦）
                                            val p = pointers.values.first()
                                            val dy = p.y - lastY
                                            lastY = p.y
                                            totalMove += kotlin.math.abs(dy)
                                            if (totalMove > slop) {
                                                if (mfNow && maxDip > 0f) {
                                                    acc = (acc + dy / 520f * maxDip).coerceIn(0f, maxDip)
                                                    diopter = acc
                                                    cam.setManualFocus(true, diopter)
                                                    focusRing = null
                                                } else if (!manualFocus) {
                                                    acc += dy
                                                    while (acc <= -evStep) { acc += evStep; stepEv(1) }
                                                    while (acc >= evStep) { acc -= evStep; stepEv(-1) }
                                                }
                                            } else if (android.os.SystemClock.uptimeMillis() - downAt > 500 && !longFired) {
                                                // 长按 = AE/AF 锁定
                                                longFired = true
                                                val next = !lockedNow
                                                aeLocked = next
                                                cam.setLock(next)
                                                if (next) {
                                                    val norm = gl.tapNorm(down.position.x, down.position.y)
                                                    if (norm != null) {
                                                        focusRing = down.position
                                                        cam.focusAt(norm.first, norm.second)
                                                    }
                                                    notify("AE / AF 已锁定 · 长按解除")
                                                } else {
                                                    focusRing = null
                                                    notify("AE / AF 已解除")
                                                }
                                                Feel.detent(ctx)
                                            }
                                        }
                                    }
                                    if (!alive) break
                                }
                                // 单指短按抬起 = 点击对焦（缩放/拖动/长按都不算）
                                if (!isZoom && totalMove <= slop && !longFired) {
                                    val norm = gl.tapNorm(down.position.x, down.position.y)
                                    if (norm != null) {
                                        focusRing = down.position
                                        cam.focusAt(norm.first, norm.second)
                                        Feel.tap(ctx)
                                    }
                                }
                                if (mfNow && maxDip > 0f && totalMove > slop) Feel.detent(ctx)
                            }
                        },
                )

                if (burstCount > 0) {
                    Text(
                        "连拍 $burstCount",
                        color = look.amber, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 10.dp, top = 6.dp),
                    )
                }
                frozen?.let { bmp ->
                    if (frozenFade > 0.01f) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = frozenFade },
                            contentScale = ContentScale.Crop,
                        )
                    }
                }

                if (cfg.grid > 0) GridOverlay(cfg.grid)
                if (cfg.level) LevelIndicator(Modifier.align(Alignment.Center))
                focusRing?.let { FocusRing(it) { focusRing = null } }
                ShutterBlades(shutterAnim.value)

                // 计算摄影状态钉标记：多帧会改变出片内容，常驻显示当前档位，
                // 点一下直接关掉回到原样。
                // 这里常驻显示当前档位，点一下直接关掉回到原样。
                val computeLabel = when {
                    burstCount > 0 -> "连拍 $burstCount"
                    cfg.stackMode == Computational.SUPER_RES -> "细节增强"
                    cfg.stackMode == Computational.DENOISE -> "多帧降噪"
                    cfg.stackMode == Computational.MULTI_EXPOSURE -> "多重曝光"
                    else -> null
                }
                if (computeLabel != null) {
                    Text(
                        computeLabel,
                        color = Dv.accentInk,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 12.dp, top = 52.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Dv.accent)
                            .iosTap { if (burstCount > 0) cam.stopBurst() else cfg.stackMode = Computational.OFF }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }

                // ------------------------------------------ 卡顶：直方图 + 四参数
                //
                // [r139] 这块从"一块压着画面的板"改成**可以收起的玻璃**：
                //  · 底色换成 look.hud（比普通浮层再透一档），画面能透过来；
                //  · 点一下收起，只剩"直方图 + ISO · 快门"一条薄片；再点展开。
                // 收起态不给它另开一个位置 —— 同一个左上角、同一块玻璃，只是
                // 长度变了。位置一变，人就得重新找它一次。
                Row(
                    Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    val histW by androidx.compose.animation.core.animateDpAsState(
                        if (hudOpen) 80.dp else 40.dp, Motion.settle(), label = "histW",
                    )
                    val histH by androidx.compose.animation.core.animateDpAsState(
                        if (hudOpen) 44.dp else 21.dp, Motion.settle(), label = "histH",
                    )
                    CamOverlayCard(
                        look,
                        Modifier
                            .animateContentSize(Motion.settle())
                            .iosTap(pressScale = 0.98f, pressDim = 0.94f, haptic = true) {
                                hudOpen = !hudOpen
                            },
                        radius = 15.dp,
                        fill = look.hud,
                        edge = look.hudEdge,
                    ) {
                        Row(
                            Modifier.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(width = histW, height = histH)
                                    .clip(RoundedCornerShape(if (hudOpen) 8.dp else 5.dp))
                                    .background(look.histogramWell)
                            ) {
                                CamHistogram(
                                    hist, look,
                                    Modifier.fillMaxSize().padding(
                                        horizontal = if (hudOpen) 5.dp else 3.dp,
                                        vertical = if (hudOpen) 5.dp else 3.dp,
                                    ),
                                )
                            }
                            androidx.compose.animation.AnimatedVisibility(
                                visible = hudOpen,
                                enter = androidx.compose.animation.fadeIn(
                                    tween(Motion.FLOW, easing = Motion.out)
                                ) + androidx.compose.animation.expandHorizontally(
                                    expandFrom = Alignment.Start,
                                    animationSpec = tween(Motion.FLOW, easing = Motion.out),
                                ),
                                exit = androidx.compose.animation.fadeOut(tween(Motion.QUICK)) +
                                    androidx.compose.animation.shrinkHorizontally(
                                        shrinkTowards = Alignment.Start,
                                        animationSpec = tween(Motion.QUICK, easing = Motion.inFast),
                                    ),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Row {
                                            CamReadout(
                                                "APERTURE", apertureText, look, width = 62.dp,
                                            )
                                            CamReadout(
                                                "ISO", "$liveIso", look, width = 52.dp,
                                                hot = manualIso,
                                            )
                                        }
                                        Spacer(Modifier.height(5.dp))
                                        Row {
                                            CamReadout(
                                                "SHUTTER", shutterText, look,
                                                width = 62.dp, hot = manualShutter,
                                            )
                                            CamReadout(
                                                "WB", awbLabels.getOrElse(awbIdx) { "AUTO" }, look,
                                                width = 52.dp,
                                                hot = awbMode != CaptureRequest.CONTROL_AWB_MODE_AUTO,
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.width(if (hudOpen) 6.dp else 7.dp))
                            ProGlyph(
                                ProIcon.Chevron, look.glassInk2,
                                Modifier.size(10.dp).graphicsLayer {
                                    // 展开时箭头朝左（收回），收起时朝右（展开）
                                    rotationZ = if (hudOpen) 0f else 180f
                                },
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                }

                // ---- 长按焦段弹出的"机身焦段表"（r148）----
                //
                // 只列**这一面机身上真有的那几颗**（anchorList 来自相机扫描），
                // 用倍数表达（0.6× / 1× / 3×），点一下就切过去 —— mm 是镜头参数，
                // 用户想的是"我要那颗 3 倍"。
                if (lensPicker) {
                    val shapeLp = RoundedCornerShape(18.dp)
                    Column(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 66.dp)
                            .shadow(
                                14.dp, shapeLp, clip = false,
                                ambientColor = Color.Black.copy(alpha = 0.5f),
                                spotColor = Color.Black.copy(alpha = 0.5f),
                            )
                            .clip(shapeLp)
                            .background(Color(0xF20A0A0B))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), shapeLp)
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            anchorList.forEach { a ->
                                val on = a.key == lens?.key
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(if (on) look.amber else Color.White.copy(alpha = 0.10f))
                                        .iosTap(pressScale = 0.94f, haptic = true) {
                                            lensPicker = false
                                            pickAnchor(a)
                                        }
                                        .padding(horizontal = 11.dp, vertical = 7.dp),
                                ) {
                                    Text(
                                        a.zoomText,
                                        color = if (on) Color(0xFF1A1008) else Color(0xFFF1EFE9),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = TextStyle(fontFeatureSettings = Dv.TABULAR),
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(
                            "点一下切到这颗 · 再长按可关",
                            color = Color(0x99F1EFE9), fontSize = 7.5.sp,
                            letterSpacing = 0.6.sp,
                        )
                    }
                }

                // ------------------------------------------ 卡底：快门选择器
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    (notice ?: toast)?.let {
                        CamNotice(
                            it,
                            Modifier
                                .align(Alignment.End)
                                .padding(bottom = 6.dp),
                            dark = look.dark,
                        )
                    }
                    // r162：下方刻度尺已经显示焦段，取景卡不再重复倍率条 ——
                    // 取景器只留给画面。
                }

                // 画面正中浮一下 "EV +0.7"：拖动时只露 0.9 秒。
                if (evBadge > 0) {
                    LaunchedEffect(evBadge) { delay(900); evBadge = 0 }
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black.copy(alpha = 0.54f))
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(
                            "EV $evText",
                            color = CamSkin.amber, fontSize = 13.sp,
                            fontWeight = FontWeight.Black, fontFamily = Dv.mono,
                        )
                    }
                }

                // r164：捏合倍率提示 —— 和 EV 提示同一位置、同一套样式。
                if (zoomBadge != null) {
                    LaunchedEffect(zoomBadge) { delay(900); zoomBadge = null }
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black.copy(alpha = 0.54f))
                            .padding(horizontal = 16.dp, vertical = 7.dp)
                    ) {
                        Text(
                            zoomBadge ?: "",
                            color = CamSkin.amber, fontSize = 15.sp,
                            fontWeight = FontWeight.Black, fontFamily = Dv.mono,
                        )
                    }
                }

                // 首次进来教一遍手势。以前是压在画面下缘的一整条横幅，
                // 现在收成两行小字贴在卡底上方 —— 不挡构图，也不常驻。
                if (hint) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 66.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color.Black.copy(alpha = 0.52f))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            "点按对焦 · 上下拖画面调曝光 · 双指变焦 · 长按锁 AE/AF",
                            color = Color.White.copy(alpha = 0.86f),
                            fontSize = 8.sp, lineHeight = 11.sp,
                        )
                    }
                }

                // 取景校准：个别机型的 SENSOR_ORIENTATION 本身是错的，
                // 这里让用户看着画面拧，拧对了记进配置。
                // 前后摄分开记 —— 这类错通常只出在一颗镜头上。
                if (calPanel) {
                    val calFront = lens?.facing == CameraCharacteristics.LENS_FACING_FRONT
                    val calNow = if (calFront) cfg.orientFront else cfg.orientRear
                    fun setCal(v: Int) {
                        if (calFront) cfg.orientFront = v else cfg.orientRear = v
                    }
                    Column(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.74f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        // 两行：标题一行、档位一行。挤成一行时「取景校准 · 后置」这七个字
                        // 会把五颗档位挤到互相压字（90° 和 180° 直接叠在一起）。
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (calFront) "取景校准 · 前置" else "取景校准 · 后置",
                                color = CamSkin.amber, fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
                            )
                            Spacer(Modifier.weight(1f))
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (cfg.mirrorPreview) CamSkin.orange
                                        else Color.White.copy(alpha = 0.10f)
                                    )
                                    .iosTap { cfg.mirrorPreview = !cfg.mirrorPreview }
                                    .padding(horizontal = 7.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    "镜像",
                                    color = if (cfg.mirrorPreview) Color(0xFF1A1008) else CamSkin.inkDim,
                                    fontSize = 8.sp, fontWeight = FontWeight.Bold,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.iosTap { calPanel = false }.padding(4.dp)) {
                                Text("好", color = CamSkin.inkDim, fontSize = 9.sp)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            listOf(-1, 0, 90, 180, 270).forEach { v ->
                                Box(
                                    Modifier
                                        .padding(end = 6.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(
                                            if (calNow == v) CamSkin.orange
                                            else Color.White.copy(alpha = 0.10f)
                                        )
                                        .iosTap { setCal(v) }
                                        .padding(horizontal = 7.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        if (v < 0) "自动" else "$v°",
                                        color = if (calNow == v) Color(0xFF1A1008)
                                        else CamSkin.inkDim,
                                        fontSize = 8.sp, fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                }
                }
            }

            // ================================================ 操作台
            Spacer(Modifier.height(10.dp))
            // ---- 第一排：画幅 / 白平衡 / 网格 / 闪光 / 翻转
            Row(
                Modifier.fillMaxWidth().height(42.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CamPillKey(
                    look, Modifier.width(60.dp).height(40.dp),
                    onClick = { cycleAspect() },
                ) {
                    Text(
                        CamOpticsLabels.aspectLabel(cfg.aspect),
                        color = look.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                CamPillKey(
                    look, Modifier.width(96.dp).height(40.dp),
                    onClick = { cycleAwb() },
                ) {
                    // 一行两个量：左边 7sp 的 "WB" 是这颗键的**身份**，右边是值。
                    // 之前是上下两行居中，胶囊又宽又空，值孤零零悬在中间 ——
                    // 和旁边的画幅胶囊（单行 4:3）不是一个节奏。
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // [r148.1] 7sp → 8.5sp。"WB" 是这颗键的身份标记，7sp 在
                        // 600dpi 屏上只有 26px 高，缩到几乎看不见；再小也不能小于
                        // 这个尺寸，否则它读起来像一粒灰。
                        Text(
                            "WB", color = look.ink3, fontSize = 8.5.sp,
                            letterSpacing = 1.2.sp, fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            awbLabels.getOrElse(awbIdx) { "AUTO" },
                            color = look.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                        )
                        // r158.2：胶囊收窄到 96dp 后不再留右侧空位（原来是为了让
                        // 值在宽胶囊里"假居中"，窄胶囊里再留就把值挤没了）。
                    }
                }
                // r158.1：模式胶囊组(画幅/白平衡)与开关圆键组(网格/闪光/翻转)
                // 中间用弹性空位分开 —— 两种形状不再均匀混排，而是两族各占一边。
                Spacer(Modifier.weight(1f))
                CamRoundKey(
                    look, 40.dp, on = cfg.grid > 0,
                    onClick = {
                        cfg.grid = (cfg.grid + 1) % 3
                        Feel.tap(ctx)
                    },
                ) { ProGlyph(ProIcon.Grid, look.ink, Modifier.size(17.dp)) }
                // 闪光（r139）：不再是"闪光 / 无"两行小字塞在圆键里 —— 一颗圆键放
                // 不下状态词，硬塞的结果是两颗 40dp 的键看起来不像同一个家族。
                // 现在只画闪电：关=灰、自动=闪电带 A、强制=琥珀实心。
                CamRoundKey(
                    look, 40.dp, on = flash != CamFlash.OFF,
                    onClick = { cycleFlash() },
                ) {
                    ProGlyph(
                        when (flash) {
                            CamFlash.ON -> ProIcon.Flash
                            CamFlash.AUTO -> ProIcon.FlashAuto
                            else -> ProIcon.Flash
                        },
                        when (flash) {
                            CamFlash.ON -> look.amber
                            CamFlash.AUTO -> look.ink
                            else -> look.ink3
                        },
                        Modifier.size(18.dp),
                    )
                }
                // 前后摄：和参考图右上那颗同位置同形状。
                CamRoundKey(look, 40.dp, onClick = { flipFacing() }) {
                    Canvas(Modifier.size(18.dp)) {
                        glyphOf(CamGlyph.flip, look.ink, size.minDimension)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // r159：分段从"圆键面板内部"移到**两根轨的正上方** —— 它控制的是
            // 这两根轨，就该和它们待在一起。原来手要在面板里切模式、再跨到面板外
            // 拖轨，两个视觉区域来回跳；现在切换和拖动在同一处完成。
            // ---- 第四排：分段。它切换上面第二排那两根轨在量什么。
            //
            // [r139] 名字必须**说清那两根轨是谁**。上一版叫「测光 / 记录 / 半格」——
            // 那三个词是三种拍摄风格，可它们真正干的事只是换了两根刻度轨的内容
            // （焦距+EV / ISO+快门 / 画幅+对焦），按下去找不到"测光"在哪。
            // 现在直接印那两根轨的名字，横着读一遍就知道点进去能调什么。
            CamSegment(
                look,
                labels = deckLabels,
                index = deckMode,
                onSelect = { if (it != deckMode) { deckMode = it; Feel.detent(ctx) } },
                modifier = Modifier.fillMaxWidth(),
            )


            Spacer(Modifier.height(6.dp))

            // ---- 第二排：两根刻度轨（内容随分段切换）
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (deckMode) {
                    1 -> {
                        CamRailRow(
                            look, isoLabels, isoIdx, "ISO", unit = "ISO",
                            onIndex = { i ->
                                if (i <= 0) {
                                    if (manualIso) { manualIso = false; pushManualExposure() }
                                } else {
                                    val v = isoStops.getOrNull(i - 1) ?: return@CamRailRow
                                    if (v != iso || !manualIso) {
                                        iso = v; manualIso = true; pushManualExposure()
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        CamRailRow(
                            // 转盘里用**短**标号（8000 / 125 / 1s）：相机厂本来就这么印，
                            // 而 "1/8000" 四位数字加斜杠在 38dp 一格的字轮里会互相挤。
                            look, shutterTick, shutterIdx, "快门", unit = "",
                            onIndex = { i ->
                                if (i <= 0) {
                                    if (manualShutter) { manualShutter = false; pushManualExposure() }
                                } else {
                                    val target = shutterStops.getOrNull(i - 1) ?: return@CamRailRow
                                    shutterNs = target.toLong(); manualShutter = true; pushManualExposure()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    2 -> {
                        CamRailRow(
                            look, aspectLabels, aspectIdx, "画幅", unit = "",
                            onIndex = { i -> cfg.aspect = aspectOrder[i.coerceIn(0, aspectOrder.lastIndex)]; Feel.tap(ctx) },
                            modifier = Modifier.weight(1f),
                        )
                        // 第二根给**对焦**，不是网格 —— 网格在第一排有专用键（点一下就
                        // 关/三分/九宫 轮一圈），再占一根轨就是把唯一的位置浪费在重复上；
                        // 而手动焦平面没有别的入口，少了它就是"换个界面把功能换没了"。
                        CamRailRow(
                            look, focusLabels, focusIdx, "对焦", unit = "",
                            onIndex = { i ->
                                if (i <= 0) {
                                    if (manualFocus) {
                                        manualFocus = false
                                        cam.setManualFocus(false, diopter)
                                    }
                                } else {
                                    val v = focusStops.getOrNull(i - 1) ?: return@CamRailRow
                                    diopter = v
                                    manualFocus = true
                                    cam.setManualFocus(true, v)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    else -> {
                        CamRailRow(
                            look, mmLabels, zoomIdx, "焦距", unit = "MM",
                            onIndex = { i -> applyZoomStop(i) },
                            modifier = Modifier.weight(1f),
                        )
                        CamRailRow(
                            look, evRailLabels, evIdx, "EV", unit = "EV",
                            onIndex = { i ->
                                val v = evStops.getOrNull(i) ?: return@CamRailRow
                                if (v != ev) {
                                    ev = v; cam.setEv(v); Feel.detent(ctx)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // ---- 第三、四排：一整块操作面板
            //
            // 参考图里这三颗圆键和底下那条分段是**坐」在同一块浅色面板上的**，
            // 不是散在页面底色上。面板让"按键区"和"显示区"分开，也给圆键的
            // 投影一个落点 —— 键浮在面板上，比浮在页面渐变上更像实物。
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    // [r171.9.92] 日光操作台降到纸灰一档，与上面的柔白圆键分层；
                    // 描边由纯白改暖灰发丝，边缘才收得住（ui-ux-pro-max: Border visibility）
                    .background(if (look.dark) Color(0xFF0E0E10) else Color(0xFFE4DDD0))
                    .border(
                        1.dp,
                        if (look.dark) Color.White.copy(alpha = 0.06f) else Color(0x2E9B9282),
                        RoundedCornerShape(26.dp),
                    )
                    .padding(top = 10.dp, bottom = 8.dp, start = 10.dp, end = 10.dp),
            ) {
            // ---- 第三排：锁定 / 快门 / 胶片
            Row(
                Modifier.fillMaxWidth().height(86.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // 行业 SOP：快门左边放"最近一张"。AE/AF 锁已由长按取景框承担，
                    // 这里不再重复占用一个键位（ProCam / Pixel / iPhone 都是长按锁定）。
                    val lastFrame = curRoll?.frames?.lastOrNull()
                    val lastFile = lastFrame?.let { RollStore.fileOf(ctx, curRoll!!, it) }
                    val lastBmp = lastFile?.let { rememberFrameBitmap(it, 96) }
                    CamRoundKey(
                        look, 52.dp, on = aeLocked,
                        onClick = { page = CamPage.Rolls; Feel.tap(ctx) },
                    ) {
                        if (lastBmp != null) {
                            androidx.compose.foundation.Image(
                                bitmap = lastBmp.asImageBitmap(),
                                contentDescription = "最近一张",
                                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(6.dp)),
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            )
                        } else {
                            Canvas(Modifier.size(20.dp)) {
                                glyphOf(CamGlyph.af, look.ink2, size.minDimension)
                            }
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    CamKeyCaption(
                        if (aeLocked) "已锁定" else (curRoll?.count?.takeIf { it > 0 }?.let { "$it 张" } ?: "卷柜"),
                        look, hot = aeLocked,
                    )
                }
                CamBigShutter(
                    look,
                    enabled = granted && countdown == 0 && !switching,
                    onClick = { shoot() },
                )
                Column(
                    Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // r155：圆键图标就是当前这支胶片的真实包装，不再是通用胶卷符号
                    CamRoundKey(look, 52.dp, onClick = { filmPickerOpen = true }) {
                        FilmBoxIcon(activeFilm, Modifier.size(26.dp))
                    }
                    Spacer(Modifier.height(5.dp))
                    // 片名用英文短名：中文后缀（"· 增感"、"· 自然色"）挤在这 8.5sp
                    // 的说明位上只会变成一坨，型号本身才是要看的东西。
                    CamKeyCaption(filmCaptionEn(filmLabel), look)
                }
            }

            }
            Spacer(Modifier.height(10.dp))
        }

        // ---------------------------------------------------------------- 浮层

        // 更多：镜头 / 卷柜 / 校准 / 设置。收在这里是因为顶条只放得下四样，
        // 而"取景校准"是排障用的，不该占常驻位置。
        if (menuOpen) {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    detectTapGestures { menuOpen = false }
                }
            )
            Column(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 44.dp, end = 14.dp)
                    .width(132.dp)
                    .shadow(14.dp, RoundedCornerShape(14.dp), clip = false, spotColor = look.shadowTint)
                    .clip(RoundedCornerShape(14.dp))
                    .background(look.card)
                    .border(1.dp, look.edge, RoundedCornerShape(14.dp))
                    .padding(vertical = 5.dp),
            ) {
                listOf(
                    // 定时器：只在菜单里，标签直接印出当前档位。
                    "定时 ${timerLabels[timerIdx]}" to { cycleTimer() },
                    // 镜头：一条入口同时给"镜头表"和"快选"。原来"镜头"和"切换镜头"
                    // 两条其实是同一件事的两面，第一次用会以为是两个功能。
                    "镜头" to { lensPicker = !lensPicker },
                    // 归位只在顶栏保留；胶卷柜顶栏图标 + 张数都能进，菜单不再重复。
                    "取景校准" to { calPanel = true },
                    "设置" to { page = CamPage.Settings },
                ).forEach { (label, act) ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .iosTap(pressDim = 0.45f, haptic = true) {
                                menuOpen = false
                                act()
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    ) {
                        Text(label, color = look.ink, fontSize = 12.sp)
                    }
                }
            }
        }

        // r154.2：底部胶片浮现面板。点右下角胶片圆键弹出，选片不自动关，由用户关。
        // 相纸按胶片官方推荐自动配（defaultPrintForFilm），不在这里选。
        if (filmPickerOpen) {
            FilmPickerSheet(
                currentFilm = activeFilm,
                onPick = { filmId, scope ->
                    val paper = defaultPrintForFilm(filmId)
                    if (scope == 1) {
                        // 装整卷
                        val cur = rolls.lastOrNull { !it.full }
                        if (cur != null) rolls = RollStore.setStock(ctx, rolls, cur.id, filmId, paper)
                        else { pendingRollFilm = filmId; pendingRollPrint = paper }
                        overrideFilm = null; overridePrint = null; overrideOnce = false
                    } else {
                        // 仅下一张：拍完自动清除
                        overrideFilm = filmId; overridePrint = paper; overrideOnce = false
                    }
                    // r154.2：选完**不自动关**。用户要能连着点几支比较取景器里的
                    // 差别；关不关由他自己决定（点 × 或点面板外面）。
                },
                onDismiss = { filmPickerOpen = false },
            )
        }

        if (countdown > 0) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "$countdown", color = Color.White, fontSize = 96.sp,
                    fontWeight = FontWeight.Thin,
                )
            }
        }
        err?.let { msg ->
            LaunchedEffect(msg) { delay(2600); err = null }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                CamNotice(msg, Modifier.padding(top = 16.dp), warm = true, dark = look.dark)
            }
        }
        if (!granted) {
            Box(
                Modifier.fillMaxSize().background(look.page.copy(alpha = 0.96f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("需要相机权限", color = look.ink, fontSize = 15.sp)
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(10.dp)).background(Dv.accent)
                            .iosTap { permLauncher.launch(Manifest.permission.CAMERA) }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) { Text("允许", color = Dv.root, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }

        // ---------------------------------------------------------------- 次级页面
        //
        // 页面盖在整台机器上（而不是替换掉它）：取景器那个 AndroidView 一旦被销毁，
        // 相机会话就断了，回到取景还得重开会话 —— 换页不该有这种代价。
        //
        // [r104] 以前是 `if (page != Camera) { Box { when (page) … } }` —— 点「胶卷」
        // 或是「SET」，整屏在**同一帧**换掉：没有进场、没有退场，取景器直接消失、
        // 柜子直接出现。这是全 App 里面积最大的一类"突然动一下"（动的是整块屏幕）。
        //
        // 现在换成 AnimatedContent。语汇与 [PageOverlay] 一致：**淡入 + 从下轻推**
        // （it/60 ≈ 屏高 1.7%，只够"说明这一层是盖上去的"，不足以变成抽屉），
        // 退场向上收回、更快（140ms），因为退场时注意力已经回到取景器上。
        // 相机的根态是**透明的**，所以进出都是在取景器上盖一层 / 揭一层，语义正确。
        androidx.compose.animation.AnimatedContent(
            targetState = page,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val home = targetState == CamPage.Camera
                val enterMs = if (home) 150 else 200
                val exitMs = if (home) 130 else 170
                (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(enterMs)) +
                    androidx.compose.animation.slideInVertically(
                        animationSpec = androidx.compose.animation.core.tween(enterMs),
                    ) { if (home) 0 else it / 60 })
                    .togetherWith(
                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(exitMs)) +
                            androidx.compose.animation.slideOutVertically(
                                animationSpec = androidx.compose.animation.core.tween(exitMs),
                            ) { if (home) it / 80 else 0 }
                    )
            },
            label = "camPage",
        ) { p ->
            if (p != CamPage.Camera) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(CamSkin.bodyInk)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val e = awaitPointerEvent()
                                    // 同根节点：只占有 down/up，放行 move，否则这一层的
                                    // scrollable（设置页、胶卷柜）会被判成"已消费"而滑不动。
                                    e.changes.forEach { c ->
                                        val down = c.pressed && !c.previousPressed
                                        if (down || !c.pressed) c.consume()
                                    }
                                }
                            }
                        }
                ) {
                    when (p) {
                        CamPage.Rolls -> RollsPage(
                            rolls = rolls,
                            capacity = cfg.rollLen,
                            onOpenRoll = { id -> rollOpen = id; page = CamPage.RollDetail },
                            onNewRoll = {
                                // 新卷装的是**主界面当前选的那支胶片** —— 换卷就是换药，
                                // 不该继承上一卷的选择（那会让人以为主界面选胶片没生效）。
                                val (list, _) = RollStore.newRoll(
                                    ctx, rolls, pendingRollFilm ?: film, pendingRollPrint ?: print, cfg.rollLen,
                                )
                                rolls = list
                            },
                            onBack = { page = CamPage.Camera },
                        )
                        CamPage.RollDetail -> {
                            val roll = rolls.firstOrNull { it.id == rollOpen }
                            if (roll == null) {
                                page = CamPage.Rolls
                            } else RollDetailPage(
                                roll = roll,
                                onBack = { rollOpen = null; page = CamPage.Rolls },
                                onRename = { name -> rolls = RollStore.rename(ctx, rolls, roll.id, name) },
                                onAddPhotos = { uris ->
                                    scope.launch(Dispatchers.IO) {
                                        val next = RollStore.importInto(ctx, rolls, roll.id, uris)
                                        withContext(Dispatchers.Main) {
                                            rolls = next
                                            Feel.toggle(ctx)
                                        }
                                    }
                                },
                                onDevelop = { frames ->
                                    // 冲洗按**这一卷的胶片**走：卷上写的是哪支，主界面就切到哪支，
                                    // 引擎收到的 film_stock 与这批底片的拍摄条件才对得上。
                                    rolls = RollStore.markDeveloped(ctx, rolls, roll.id, frames.map { it.id }.toSet())
                                    // 单张冲洗时优先给它 DNG：主界面那条 importRaw 会把
                                    // 传感器原始数据解成**线性 ProPhoto** 再喂给引擎 ——
                                    // 引擎要的就是这个（input_cctf_decoding=false）。
                                    // 拿 8bit sRGB JPEG 去冲洗，等于先让手机 ISP 冲了一遍，
                                    // 引擎再冲第二遍，颗粒和趾肩都对不上。
                                    // 多张走批量（仍是 JPEG），避免一批里混两种色彩空间。
                                    val uris = frames.map { f ->
                                        val raw = f.raw?.let { File(RollStore.dirOf(ctx, roll.id), it) }
                                        val u = if (frames.size == 1 && raw != null && raw.exists())
                                            Uri.fromFile(raw)
                                        else Uri.fromFile(RollStore.fileOf(ctx, roll, f))
                                        Diagnostics.log("roll", "冲洗 ${f.id} → ${u.lastPathSegment}")
                                        u
                                    }
                                    // r153：冲洗优先按**拍摄时实际用的胶片**。逐张覆盖过的帧
                                    // 带着自己的 film/print；没覆盖的回退到卷的。多张混片时取
                                    // 第一张的（进主界面后仍可改选别的胶片）。
                                    val devFilm = frames.firstOrNull()?.film ?: roll.stock
                                    val devPrint = frames.firstOrNull()?.print ?: roll.print
                                    Diagnostics.log("roll", "冲洗胶片 $devFilm / $devPrint" +
                                        if (frames.firstOrNull()?.film != null) "（逐张指定）" else "（本卷）")
                                    onDevelop(uris, devFilm, devPrint)
                                },
                                onDeleteFrames = { ids -> rolls = RollStore.removeFrames(ctx, rolls, roll.id, ids) },
                                onDeleteRoll = {
                                    rolls = RollStore.removeRoll(ctx, rolls, roll.id)
                                    rollOpen = null
                                    page = CamPage.Rolls
                                },
                            )
                        }
                        CamPage.Lens -> LensPage(
                            // **全机**镜头表：前摄 + 后摄的超广角/主摄/长焦都在这。
                            // 只传当前朝向那一面的话，站在前摄进来就只有一颗，
                            // 用户会以为"这机器只检测到一颗镜头"。
                            lenses = scan?.lenses.orEmpty().ifEmpty { anchorList },
                            current = lens,
                            onPick = { l -> pickLens(l); page = CamPage.Camera },
                            onBack = { page = CamPage.Camera },
                            onRefresh = {
                                cam.rescan()
                                notify("镜头表已重新扫描")
                            },
                        )
                        CamPage.Adjust -> AdjustPage(cfg) { page = CamPage.Settings }
                        CamPage.Settings -> SettingsPage(
                            cfg = cfg,
                            caps = caps,
                            previewInfo = previewInfo,
                            tweaks = tweaks,
                            enabledTweaks = enabledTweaks,
                            rollCount = rolls.size,
                            rollFrames = rolls.sumOf { it.count },
                            curRoll = curRoll,
                            rawCapable = rawCapable,
                            onToggleTweak = { id, on ->
                                enabledTweaks = if (on) enabledTweaks + id else enabledTweaks - id
                                cam.setTweaks(enabledTweaks)
                            },
                            sound = cfg.sound,
                            onSound = { cfg.sound = it },
                            onRolls = { page = CamPage.Rolls },
                            onAdjust = { page = CamPage.Adjust },
                            onLens = { page = CamPage.Lens },
                            onBurst = { cam.startBurst(10) },
                            burstCount = burstCount,
                            stackMode = cfg.stackMode,
                            stackCount = cfg.stackCount,
                            virtualAperture = cfg.virtualAperture,
                            onStackMode = { cfg.stackMode = it },
                            onStackCount = { cfg.stackCount = it },
                            onVirtualAperture = { cfg.virtualAperture = it },
                            livePhoto = cfg.livePhoto,
                            onLivePhoto = { cfg.livePhoto = it },
                            volumeKeyAction = cfg.volumeKeyAction,
                            saveGps = cfg.saveGps,
                            onVolumeKeyAction = { cfg.volumeKeyAction = it },
                            onSaveGps = { cfg.saveGps = it },
                            onBackup = {
                                val f = SettingsBackup.backup(ctx)
                                notify(if (f != null) "设置已备份到 ${f.absolutePath}" else "设置备份失败")
                            },
                            onRestore = { restoreLauncher.launch("*/*") },
                            dcpNames = dcpProfiles.map { it.name },
                            dcpSelected = dcpSelected,
                            onImportDcp = { dcpLauncher.launch("*/*") },
                            onSelectDcp = { name ->
                                dcpSelected = name
                                Dcp.select(ctx, name)
                            },
                            onBack = { page = CamPage.Camera },
                        )
                        CamPage.Camera -> Unit
                    }
                }
            }
        }
    }
}

// ================================================================ 页面枚举

/** 取景页之外的功能，各自独占一页。 */
enum class CamPage { Camera, Rolls, RollDetail, Lens, Adjust, Settings }

/**
 * 参数栏上的五格。真实相机的专业模式就是这五个：曝光补偿 / 快门 / 感光度 / 对焦 / 白平衡。
 * [short] 是格子里的刻字（像相机顶盖），[title] 是标尺标题。
 */
enum class CamParam(val title: String, val short: String, val unitHint: String) {
    Ev("曝光补偿", "曝光", "整体提亮或压暗，不影响景深与噪点"),
    Shutter("快门", "快门", "越慢越亮，但手抖会糊"),
    Iso("感光度", "感光", "越高越亮，噪点也越多"),
    Focus("对焦", "对焦", "拖到某个距离就固定住，不会再被自动对焦抢走"),
    Awb("白平衡", "白平衡", "日光灯偏绿、阴天偏蓝，选对场景颜色才正"),
}

// ================================================================ 配置

class CamCfg(
    aspect: Float, maxMp: Int, heif: Boolean, quality: Int,
    grid: Int, level: Boolean, timer: Int, saveGallery: Boolean,
    orientRear: Int, orientFront: Int, mirrorFront: Boolean, mirrorPreview: Boolean,
    look: CamLut.CamLook,
    mix: Float, grain: Float, halation: Float, glow: Float, vignette: Float,
    photoRot: Int, sound: Boolean,
    rollLen: Int, engineFit: Boolean, raw: Boolean,
    /** 取景滤镜总闸：关掉就直通（不套查找表、不加光晕/颗粒/暗角）。 */
    previewFilter: Boolean = true,
    /** 长焦防果冻：预览时请求更高帧率，逼 HAL 用读出更快的 sensor 模式。 */
    teleSmooth: Boolean = true,
    stackMode: Int = 0,
    stackCount: Int = 4,
    virtualAperture: Float = 0f,
    livePhoto: Boolean = false,
    /** 音量键：0 原样 1 快门 2 EV 3 变焦。 */
    volumeKeyAction: Int = 0,
    /** 把 GPS 写进照片 EXIF（只写本地，不上传）。 */
    saveGps: Boolean = false,
) {
    var aspect by mutableFloatStateOf(aspect)
    var maxMp by mutableIntStateOf(maxMp)
    var heif by mutableStateOf(heif)
    var quality by mutableIntStateOf(quality)
    var grid by mutableIntStateOf(grid)
    var level by mutableStateOf(level)
    var timer by mutableIntStateOf(timer)
    var saveGallery by mutableStateOf(saveGallery)
    /**
     * 取景旋转的手动校正（-1 = 自动，否则 0/90/180/270）。
     *
     * 后摄与前摄**各一份**。公式按 `SENSOR_ORIENTATION` 与重力姿态算，绝大多数
     * 机器都对；个别机型把前摄的 `SENSOR_ORIENTATION` 写错，只能让用户自己拧。
     * 共用一份的话，为修前摄拧的 180° 会把本来正确的后摄一起拧歪。
     */
    var orientRear by mutableIntStateOf(orientRear)
    var orientFront by mutableIntStateOf(orientFront)
    var mirrorFront by mutableStateOf(mirrorFront)

    /** 取景里的强制镜像（不分前后摄）。左右颠倒时的手动出口。 */
    var mirrorPreview by mutableStateOf(mirrorPreview)

    var look by mutableStateOf(look)
    var mix by mutableFloatStateOf(mix)
    var grain by mutableFloatStateOf(grain)
    var halation by mutableFloatStateOf(halation)
    var glow by mutableFloatStateOf(glow)
    var vignette by mutableFloatStateOf(vignette)

    /**
     * 照片方向的手动兜底（0 / 90 / 180 / 270，默认 0 = 自动）。
     *
     * 公式按 `SENSOR_ORIENTATION` 与屏幕旋转算，绝大多数机器都对。个别机型把
     * `SENSOR_ORIENTATION` 写错（工程机、外接摄像头、定制 ROM），公式怎么算都差 90/180，
     * 这时候只能让用户自己拧过来 —— 它不是补丁，是安全出口。
     */
    var photoRot by mutableIntStateOf(photoRot)

    /** 机械声。关掉以后仍然保留震动（有些场合只能静音）。 */
    var sound by mutableStateOf(sound)

    /** 一卷拍多少张（135 常见 36，也有 24；120 卷 12/16）。 */
    var rollLen by mutableIntStateOf(rollLen)

    /**
     * 底片中立：拍照时关掉锐化与降噪涂抹、色差校正拉到高质量、场景/特效模式一律禁用。
     *
     * 为什么要这一项：冲洗引擎是按**胶片**的密度曲线和光谱响应算的，它需要一张尽量
     * "没被相机处理过"的输入。相机默认那套锐化 + 强降噪会把细小的纹理先抹平、再在
     * 边缘加一圈光晕，引擎再往上叠颗粒和光晕时，两套处理互相打架 —— 出来的东西既不像
     * 数码也不像胶片。关掉它们，把"成像"这件事交给引擎。
     */
    var engineFit by mutableStateOf(engineFit)

    /** RAW：拍照时额外写一份 DNG（真 RAW，不是把 JPEG 改个后缀）。 */
    var raw by mutableStateOf(raw)

    /**
     * 取景滤镜总闸。
     *
     * 关掉 = 直通：不套查找表，也不加光晕/眩光/颗粒/暗角，取景器里是**底片本来的样子**。
     * 与「胶片强度」是两层：那个是浓淡，这个是开关 —— 想要干净的取景、只在成片里
     * 上胶片的时候用它。**不影响拍照**，冲洗仍然按这一卷的胶片来。
     */
    var previewFilter by mutableStateOf(previewFilter)

    /**
     * 长焦防果冻。
     *
     * 开着时预览请求 60 fps 上下的目标帧率 —— HAL 必须换到读出更快的 sensor 模式，
     * 逐行读出造成的斜切会明显减半。代价：50 Hz 灯光下可能出现横带，那种场合关掉它。
     * 只影响**预览**，拍照一律走这颗 sensor 的正常档。
     */
    var teleSmooth by mutableStateOf(teleSmooth)

    /** 0=关 1=多帧降噪 2=细节增强（同尺寸，不放大）3=多重曝光。 */
    var stackMode by mutableIntStateOf(stackMode)
    var stackCount by mutableIntStateOf(stackCount)
    /** 0=关；否则是 f 值，越小越虚。 */
    var virtualAperture by mutableFloatStateOf(virtualAperture)
    /** 真实 Live Photo：按快门前后各取一点取景帧，编码后封进 JPEG。 */
    var livePhoto by mutableStateOf(livePhoto)
    var volumeKeyAction by mutableIntStateOf(volumeKeyAction)
    var saveGps by mutableStateOf(saveGps)

    fun persistKey(): String = "$aspect|$maxMp|$heif|$quality|$grid|$level|$timer|$saveGallery|" +
        "$orientRear|$orientFront|$mirrorFront|$mirrorPreview|${look.key()}|$mix|$grain|$halation|$glow|" +
        "$vignette|$photoRot|$sound|$rollLen|$engineFit|$raw|$previewFilter|$teleSmooth|" +
        "$stackMode|$stackCount|$virtualAperture|$livePhoto|$volumeKeyAction|$saveGps"

    fun save(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putFloat("aspect", aspect)
            .putInt("maxMp", maxMp)
            .putBoolean("heif", heif)
            .putInt("quality", quality)
            .putInt("grid", grid)
            .putBoolean("level", level)
            .putInt("timer", timer)
            .putBoolean("saveGallery", saveGallery)
            .putInt("orient", orientRear)
            .putInt("orientFront", orientFront)
            .putBoolean("mirror", mirrorFront)
            .putBoolean("mirrorPreview", mirrorPreview)
            .putString("look", look.key())
            .putFloat("mix", mix)
            .putFloat("grain", grain)
            .putFloat("halation", halation)
            .putFloat("glow", glow)
            .putFloat("vignette", vignette)
            .putBoolean("previewFilter", previewFilter)
            .putBoolean("teleSmooth", teleSmooth)
            .putInt("stackMode", stackMode)
            .putInt("stackCount", stackCount)
            .putFloat("virtualAperture", virtualAperture)
            .putBoolean("livePhoto", livePhoto)
            .putInt("volumeKeyAction", volumeKeyAction)
            .putBoolean("saveGps", saveGps)
            .putInt("photoRot", photoRot)
            .putBoolean("sound", sound)
            .putInt("rollLen", rollLen)
            .putBoolean("engineFit", engineFit)
            .putBoolean("raw", raw)
            .putInt("geoRev", GEO_REV)
            .apply()
    }

    companion object {
        private const val PREF = "cam_prefs"

        /**
         * 取景几何的版本号。
         *
         * 手动校正角是**存盘**的。方向算式一改，上一版存下的 90/180/270 就变成了
         * "在正确画面上再拧一次"，而界面上只有取景器角上一行小字 —— 用户看到的就是
         * "明明修好了，装上还是歪的"。所以几何口径一变，就把存盘的校正与照片方向
         * 一次性清零，让新算式自己说话。
         */
        private const val GEO_REV = 3

        fun load(ctx: Context): CamCfg {
            val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val geoRev = p.getInt("geoRev", 0)
            val geoFresh = geoRev >= GEO_REV
            fun look(): CamLut.CamLook {
                val k = p.getString("look", null) ?: return CamLut.CamLook()
                val a = k.split("_").mapNotNull { it.toIntOrNull() }
                if (a.size != 4) return CamLut.CamLook()
                return CamLut.CamLook(
                    pushEv = a[0] / 10f, gamma = a[1] / 100f,
                    ccM = a[2] / 10f, ccY = a[3] / 10f,
                )
            }
            return CamCfg(
                aspect = p.getFloat("aspect", 4f / 3f),
                // 高分辨率档（48MP）默认不打开：每张要等半秒、还占几十兆内存
                // 0 = 不设上限，用这颗 sensor 能出的最大 JPEG（含 48/64/108MP 高像素档）
                maxMp = p.getInt("maxMp", 0).coerceAtLeast(0),
                heif = p.getBoolean("heif", false),
                quality = p.getInt("quality", 100),
                grid = p.getInt("grid", 1),
                level = p.getBoolean("level", false),
                timer = p.getInt("timer", 0),
                saveGallery = p.getBoolean("saveGallery", true),
                orientRear = if (geoFresh) p.getInt("orient", -1) else -1,
                orientFront = if (geoFresh) p.getInt("orientFront", -1) else -1,
                mirrorFront = p.getBoolean("mirror", true),
                mirrorPreview = p.getBoolean("mirrorPreview", false),
                look = look(),
                mix = p.getFloat("mix", 1f),
                grain = p.getFloat("grain", 0.022f),
                halation = p.getFloat("halation", 0.35f),
                glow = p.getFloat("glow", 0.18f),
                vignette = p.getFloat("vignette", 0.16f),
                photoRot = if (geoFresh) p.getInt("photoRot", 0) else 0,
                sound = p.getBoolean("sound", true),
                // 135 的标准卷是 36 张；测试时嫌长可以在设置里改成 12/24
                rollLen = p.getInt("rollLen", 36).let { if (it in listOf(12, 24, 36)) it else 36 },
                engineFit = p.getBoolean("engineFit", true),
                raw = p.getBoolean("raw", false),
                previewFilter = p.getBoolean("previewFilter", true),
                teleSmooth = p.getBoolean("teleSmooth", true),
                stackMode = p.getInt("stackMode", 0).coerceIn(0, 3),
                stackCount = p.getInt("stackCount", 4).coerceIn(2, 10),
                virtualAperture = p.getFloat("virtualAperture", 0f),
                livePhoto = p.getBoolean("livePhoto", false),
                volumeKeyAction = p.getInt("volumeKeyAction", 0).coerceIn(0, 3),
                saveGps = p.getBoolean("saveGps", false),
            )
        }
    }
}

// ================================================================ 小件

/**
 * 专业模式参数行里的一格：`ISO 800`。
 *
 * 排版照取景框顶缘那行小字：键名小一号、值大一号，都压在同一根基线上，下面
 * 一条刻线。选中时整格转成全琥珀、刻线亮起来 —— 这是"正在调这一项"的唯一提示。
 *
 * 触摸区是 **34dp 高**，比字本身大得多：8sp 的字只有 12dp 高，按不准的话用户会
 * 以为"点了没反应"（上一版就是这么被误判成按钮坏了）。
 */
@Composable
private fun ProParamCell(
    key: String,
    value: String,
    selected: Boolean,
    manual: Boolean,
    onClick: () -> Unit,
) {
    val ctx = LocalContext.current
    val tap by rememberUpdatedState(onClick)
    val on by animateFloatAsState(if (selected) 1f else 0f, spring(stiffness = 900f), label = "proCell")

    Column(
        Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(3.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val d = awaitFirstDown(requireUnconsumed = false)
                    d.consume()
                    Feel.tap(ctx)
                    var up = false
                    while (true) {
                        val e = awaitPointerEvent()
                        val ch = e.changes.firstOrNull { it.id == d.id } ?: break
                        ch.consume()
                        if (!ch.pressed) {
                            up = true
                            break
                        }
                    }
                    if (up) tap()
                }
            }
            .padding(horizontal = 5.dp),
        verticalArrangement = Arrangement.Bottom,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                key,
                color = CamSkin.amber.copy(alpha = 0.50f + 0.42f * on),
                fontSize = 6.8.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = Dv.mono,
                maxLines = 1,
            )
            Spacer(Modifier.width(3.5.dp))
            Text(
                value,
                color = CamSkin.amber.copy(alpha = if (on > 0.5f || manual) 1f else 0.72f),
                fontSize = 9.6.sp,
                fontWeight = FontWeight.Black,
                fontFamily = Dv.mono,
                maxLines = 1,
                style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.9f), Offset(0f, 1.2f), 2.4f)),
            )
        }
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.6.dp)
                .background(CamSkin.amber.copy(alpha = 0.95f * on))
        )
        Spacer(Modifier.height(2.dp))
    }
}

/**
 * RAW 铭牌。
 *
 * 它是这台机器上唯一一个**印字**的按键 —— 因为 RAW 本来就不是一个图形概念，
 * 相机厂也是直接在机背上印 "RAW"。做成圆钮时那三个字母只有 5sp，糊成一团；
 * 改成一块嵌进壳里的小方铭牌，字能放大到 6.6sp 并把字距拉开，一眼就读得出来。
 * 开启时底缘亮一条琥珀刻线（像拨到 ON 的指示），不是整块发光。
 */
@Composable
private fun RawPlate(
    on: Boolean,
    enabled: Boolean,
    width: Dp,
    height: Dp,
    onClick: () -> Unit,
) {
    var down by remember { mutableStateOf(false) }
    val sink by animateFloatAsState(if (down) 0.95f else 1f, spring(stiffness = 1700f), label = "rawSink")
    val tap by rememberUpdatedState(onClick)
    val w = width
    val h = height
    Box(
        Modifier
            .size(w, h)
            .graphicsLayer {
                scaleX = sink
                scaleY = sink
                alpha = if (enabled) 1f else 0.40f
            }
            .clip(RoundedCornerShape(h * 0.24f))
            .background(
                Brush.verticalGradient(
                    0f to Color(0xFF131217),
                    1f to Color(0xFF1C1B21),
                )
            )
            .drawWithContent {
                drawContent()
                // 上沿暗、下沿淡反光：一块压进壳里的薄铭牌
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.62f),
                        0.45f to Color.Transparent,
                        1f to Color.White.copy(alpha = 0.06f),
                    ),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(this.size.height * 0.26f),
                    style = Stroke(1.6.dp.toPx()),
                )
                if (on) drawLine(
                    CamSkin.amber,
                    Offset(this.size.width * 0.10f, this.size.height - 1.1.dp.toPx()),
                    Offset(this.size.width * 0.90f, this.size.height - 1.1.dp.toPx()),
                    1.6.dp.toPx(), StrokeCap.Round,
                )
            }
            .pointerInput(enabled) {
                detectTapGestures(
                    onPress = { down = true; tryAwaitRelease(); down = false },
                    // 不能在这里判 enabled：RAW 不支持时按下去要能弹一句原因
                    onTap = { tap() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "RAW",
            color = if (on) CamSkin.amber else CamSkin.ink.copy(alpha = 0.62f),
            fontSize = 7.2.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 1.0.sp,
            maxLines = 1,
        )
    }
}

/**
 * 焦段胶囊：`1×` + 一个小上箭头（提示"点这里会从上面下来一排镜头"）。
 *
 * 数字放在胶囊里、箭头紧跟其后，是参考机上那颗「1×」的做法 —— 也是唯一不会
 * 让数字和符号互相挤的设计：胶囊可以随便加宽，圆钮不行。
 */
@Composable
private fun ZoomChip(text: String, open: Boolean, onClick: () -> Unit) {
    val ctx = LocalContext.current
    var down by remember { mutableStateOf(false) }
    val sink by animateFloatAsState(if (down) 0.95f else 1f, spring(stiffness = 1600f), label = "chipSink")
    val tap by rememberUpdatedState(onClick)
    val h = 27.dp
    Row(
        Modifier
            .height(h)
            .widthIn(min = 52.dp)
            .graphicsLayer {
                scaleX = sink
                scaleY = sink
            }
            .clip(RoundedCornerShape(h / 2))
            .background(
                Brush.verticalGradient(
                    0f to Color(0xEE17161B),
                    1f to Color(0xEE0C0B0F),
                )
            )
            .drawWithContent {
                drawContent()
                drawRoundRect(
                    color = if (open) CamSkin.amber.copy(alpha = 0.50f)
                    else Color.White.copy(alpha = 0.13f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2),
                    style = Stroke(1.dp.toPx()),
                )
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        down = true
                        Feel.tap(ctx)
                        tryAwaitRelease()
                        down = false
                    },
                    onTap = { tap() },
                )
            }
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text,
            color = if (open) CamSkin.amber else CamSkin.ink,
            fontSize = 9.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
        Spacer(Modifier.width(4.dp))
        Canvas(Modifier.size(width = 7.dp, height = 5.dp)) {
            val p = Path().apply {
                moveTo(0f, this@Canvas.size.height)
                lineTo(this@Canvas.size.width / 2f, 0f)
                lineTo(this@Canvas.size.width, this@Canvas.size.height)
            }
            drawPath(
                p,
                if (open) CamSkin.amber else CamSkin.inkFaint,
                style = Stroke(1.3.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

/**
 * 快门帘：两片黑帘从上下合拢，再退回原位。
 *
 * [p] 由 `Animatable` 给出：0 → 1 是合拢，1 → 0 是张开。中间那 42% 的行程用来关、
 * 58% 用来开 —— 真机也是"关得快、开得稍慢"，反过来会显得拖沓。
 *
 * 它**只画在取景窗内**。拍照时整块屏幕闪白是闪光灯的语义；快门只是一个机械动作，
 * 让它留在玻璃里，机身和按键一动不动，这才像一台相机。
 */
@Composable
private fun ShutterBlades(p: Float) {
    if (p <= 0.001f) return
    Canvas(Modifier.fillMaxSize()) {
        // ---- 镜间快门（六片叶片）----
        //
        // 旧版是上下两片黑帘对合，那是**焦平面**帘幕的走法；紧凑胶片机（哈苏、
        // 禄来、旁轴）是镜间快门：叶片从四周旋进来，中间的六边形孔越收越小，
        // 收到一个点，再反向打开。所以在画面正中会看到"一个洞收紧"的过程，
        // 而不是"两块黑板压过来"。
        //
        // 画法：把画布转 60° 画 6 次同一块"半平面"（y > hole 的矩形），
        // 六块的并集正好覆盖除中心正六边形以外的全部，洞的半径 = hole。
        val close = (p * p * (3f - 2f * p)).coerceIn(0f, 1f)   // smoothstep：起手慢、收口快
        val cx = size.width / 2f
        val cy = size.height / 2f
        val big = maxOf(size.width, size.height) * 1.35f
        // 洞的最大半径 = 画幅**对角线的一半**（再多一点）：这样 p=0 时叶片刚好在
        // 画框外（全开），一合闸四角先暗下来、再往里收 —— 叶片的过程才看得见。
        // 之前按 big 的比例取，前 60% 的时间里叶片全在画框外，等于没有动画。
        val holeMax = kotlin.math.hypot(cx, cy) * 1.02f
        val hole = holeMax * (1f - close)
        val ink = Color(0xFF08080A)
        val rim = Color.White.copy(alpha = 0.10f + 0.14f * close)
        for (k in 0 until 6) {
            rotate(k * 60f, pivot = Offset(cx, cy)) {
                val blade = Path().apply {
                    moveTo(cx - big, cy + hole)
                    lineTo(cx + big, cy + hole)
                    lineTo(cx + big, cy + big)
                    lineTo(cx - big, cy + big)
                    close()
                }
                drawPath(blade, ink)
                // 叶片前缘的一道细高光：没有它，六块黑三角合起来就是一坨死黑，
                // 看不出"叶片在转"。亮度跟着闭合度走，合上时反而最亮。
                drawLine(rim, Offset(cx - big, cy + hole), Offset(cx + big, cy + hole), 1.4.dp.toPx())
            }
        }
    }
}

/** 取景装饰：网格。0=关，1=三分，2=九宫（四线）。 */
@Composable
private fun GridOverlay(style: Int) {
    Canvas(Modifier.fillMaxSize()) {
        val line = Color.White.copy(alpha = 0.13f)
        val w = 0.7.dp.toPx()
        val splits = if (style == 1) listOf(1f / 3f, 2f / 3f) else listOf(0.25f, 0.5f, 0.75f)
        for (f in splits) {
            drawLine(line, Offset(size.width * f, 0f), Offset(size.width * f, size.height), w)
            drawLine(line, Offset(0f, size.height * f), Offset(size.width, size.height * f), w)
        }
        drawLine(
            Color.White.copy(alpha = 0.20f),
            Offset(size.width / 2 - 9.dp.toPx(), size.height / 2),
            Offset(size.width / 2 + 9.dp.toPx(), size.height / 2), 1.dp.toPx(),
        )
    }
}

/** 点按对焦的方框：出现时缩一下，1.1 秒后自己消失。 */
@Composable
private fun FocusRing(at: Offset, onGone: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val scale by animateFloatAsState(if (shown) 1f else 1.6f, spring(stiffness = 900f), label = "focusScale")
    Canvas(Modifier.fillMaxSize()) {
        val r = 26.dp.toPx() * scale
        val c = Offset(at.x.coerceIn(r, size.width - r), at.y.coerceIn(r, size.height - r))
        drawCircle(CamSkin.amber.copy(alpha = 0.9f), radius = r, center = c, style = Stroke(1.4.dp.toPx()))
        // 四个角
        val a = r * 0.55f
        for (sx in listOf(-1f, 1f)) for (sy in listOf(-1f, 1f)) {
            drawLine(
                CamSkin.amber, Offset(c.x + sx * a, c.y + sy * r * 0.55f),
                Offset(c.x + sx * r * 0.55f, c.y + sy * r * 0.55f), 1.6.dp.toPx(),
            )
        }
    }
    LaunchedEffect(Unit) {
        delay(1100)
        onGone()
    }
}

/**
 * 屏幕轴：把"屏幕的右 / 上"换算成**机身自然坐标系**里的向量。
 *
 * 水平仪算的是**取景画面里的地平线**，不是"机身竖着时的倾角"。以前直接取了
 * 加速度计的 x —— 那是自然竖持的横向轴。相机页是横屏窗口，机身横过来之后
 * 横向轴变成了 y，于是画面明明端平了，那条线还是斜着/竖直的。
 *
 * @param deg `Display.getRotation()` 的度数（0/90/180/270）
 */
private fun screenAxes(deg: Int): Pair<Offset, Offset> = when (((deg % 360) + 360) % 360) {
    90 -> Offset(0f, -1f) to Offset(1f, 0f)
    180 -> Offset(-1f, 0f) to Offset(0f, -1f)
    270 -> Offset(0f, 1f) to Offset(-1f, 0f)
    else -> Offset(1f, 0f) to Offset(0f, 1f)
}

/**
 * 重力在**屏幕坐标系**里的分量（x = 屏幕右向，y = 屏幕上向），已平滑。
 *
 * 与 [rememberCamTilt] 的区别：那个给机壳高光用，必须留在机身坐标里（光照跟着
 * 物理机身走，跟屏幕怎么摆无关）；这个给水平仪用，必须转到屏幕坐标里。
 */
@Composable
private fun rememberScreenTilt(): Offset {
    val ctx = LocalContext.current
    var tilt by remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(Unit) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val (sx, sy) = screenAxes(DevicePosture.rotation)
                val ax = e.values[0]
                val ay = e.values[1]
                // 加速度计报的是"上"的方向；屏幕上向的分量为 0 就是端平。
                val nx = (-(ax * sx.x + ay * sx.y) / 9.81f).coerceIn(-1f, 1f)
                val ny = ((ax * sy.x + ay * sy.y) / 9.81f).coerceIn(-1f, 1f)
                val cur = tilt
                if (abs(cur.x - nx) > 0.008f || abs(cur.y - ny) > 0.008f) {
                    tilt = Offset(cur.x + (nx - cur.x) * 0.4f, cur.y + (ny - cur.y) * 0.4f)
                }
            }

            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
        }
        if (sensor != null) runCatching {
            sm?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        }
        onDispose { runCatching { sm?.unregisterListener(listener) } }
    }
    return tilt
}

/**
 * 水平仪：一条随屏幕倾斜滑动的横线，端平时线变亮并转成琥珀色。
 *
 * 「端平」的判据是**屏幕上向的重力分量**：手机横着拿、画面上缘朝上时它是 +1，
 * 画面转正时水平分量为 0 —— 与机身是横是竖无关。
 */
@Composable
private fun LevelIndicator(modifier: Modifier = Modifier) {
    val tilt = rememberScreenTilt()
    // 只有接近水平才把倾斜量当"横滚"：手机竖着拿（|ny| 很小）时这条线没有意义，
    // 这时候压暗到几乎看不见，而不是画一条乱转的线。
    val honest = abs(tilt.y).coerceIn(0f, 1f)
    val roll = if (honest > 0.45f) tilt.x else 0f
    val level = 1f - (abs(roll) * 6.5f).coerceAtMost(1f)
    Canvas(modifier.size(width = 168.dp, height = 44.dp)) {
        val cx = size.width / 2
        val cy = size.height / 2
        val a = (0.14f + level * 0.72f) * (0.45f + honest * 0.55f)
        val slope = roll * 70.dp.toPx()
        val tint = if (level > 0.86f) CamSkin.amber else Color.White
        // 主刻线：两端略收，端平时收得更短（相机厂的习惯 —— 对上了就"收拢"）
        val half = (66.dp.toPx() - level * 10.dp.toPx()).coerceAtLeast(40.dp.toPx())
        drawLine(
            tint.copy(alpha = a),
            Offset(cx - half, cy + slope),
            Offset(cx + half, cy - slope),
            1.5.dp.toPx(),
            cap = StrokeCap.Round,
        )
        // 中缝：定住"画面中心在哪"，线跑偏时才有参照
        drawLine(
            Color.White.copy(alpha = 0.34f),
            Offset(cx - 6.dp.toPx(), cy),
            Offset(cx + 6.dp.toPx(), cy),
            1.2.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

/** 参数不可用时的说明页（嵌在 PRO 页右侧）。 */
@Composable
fun UnsupportedRuler(title: String, note: String, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 10.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Text(title, color = CamSkin.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(note, color = CamSkin.inkFaint, fontSize = 10.sp, lineHeight = 15.sp)
        Spacer(Modifier.height(10.dp))
        PageChip("关闭", false) { onClose() }
    }
}

// ================================================================ 存取

/**
 * 把 HAL 出的一张 JPEG 变成可以进卷的底片。
 *
 * 只做两件事：需要时转成 HEIF（体积减半），以及在转码过程中把方向烧正
 * （HEIF 重编码会丢掉 EXIF，必须先把像素转过来）。**不做任何"美化"** ——
 * 反差、饱和度、锐化都不在这里加，那些是冲洗引擎的活。相机多改一分，
 * 引擎就少一分可用的动态范围。
 */
private fun encodeNegative(ctx: Context, jpeg: ByteArray, heif: Boolean): Pair<ByteArray, String>? {
    return runCatching {
        var bytes = jpeg
        var ext = "jpg"
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        val px = bounds.outWidth.toLong() * bounds.outHeight
        if (heif && px in 1..16_000_000L && HeifExport.available) {
            val raw = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
            if (raw != null) {
                val upright = uprightByExif(raw, jpeg)
                val enc = HeifExport.encode(ctx, upright, 96, "", emptyMap())
                upright.recycle()
                if (enc != null) { bytes = enc; ext = "heic" }
                else Diagnostics.log("cam", "HEIF 编码失败，这张按 JPEG 存")
            }
        }
        bytes to ext
    }.getOrNull()
}

/** 底片的像素尺寸（只读文件头，不整张解码）。 */
private fun negativeSize(bytes: ByteArray): Pair<Int, Int>? = runCatching {
    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, b)
    if (b.outWidth > 0) b.outWidth to b.outHeight else null
}.getOrNull()

/**
 * 另存一份到系统相册（`DCIM/Deyva`）。
 *
 * 卷是工作副本（会被冲洗、会被删），相册是用户自己的照片 —— 两个都要有。
 * 关掉「保存到系统相册」就只留卷里的底片。
 */
private fun mirrorToGallery(ctx: Context, bytes: ByteArray, ext: String, ts: Long) {
    runCatching {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(ts))
        val name = "Deyva_$stamp.${if (ext == "heic") "heic" else "jpg"}"
        val mime = if (ext == "heic") "image/heif" else "image/jpeg"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Deyva")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                // 写不进去就别把 IS_PENDING 置 0：那样相册里会多出一张 0 字节的
                // 可见空图（比留一个隐藏占位还糟）。写失败直接删掉这一行。
                val okWrite = runCatching {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: error("相册写入流打不开")
                }.isSuccess
                if (!okWrite) {
                    runCatching { ctx.contentResolver.delete(uri, null, null) }
                    error("相册写入失败")
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                ctx.contentResolver.update(uri, values, null, null)
                Diagnostics.log("cam", "相册另存 DCIM/Deyva/$name ${bytes.size / 1024}KB")
            }
        } else {
            val dir = File(ctx.filesDir, "negatives").apply { mkdirs() }
            File(dir, name).writeBytes(bytes)
        }
    }.onFailure {
        Diagnostics.notice(ctx, "照片已存入本卷，系统相册写入失败", "cam")
    }
}

/**
 * 把 RAW 也写进相册。
 *
 * 之前 DNG 只落在应用的私有目录（`filesDir/rolls/...`）里 —— 卷里看得见，但用户
 * 从相册、从文件管理器、从数据线拔出来的时候，**只有 JPG**。所以"开了 RAW 导出的
 * 还是 JPG"不是开关没生效，是 RAW 从来没走到系统相册那一层。
 *
 * 这里和 JPEG 走同一套 MediaStore 流程，只是 MIME 用 image/x-adobe-dng、
 * 后缀 .dng。Lightroom / Snapseed / RawTherapee 都能直接认。
 */
private fun mirrorRaw(ctx: Context, bytes: ByteArray, ts: Long) {
    runCatching {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(ts))
        val name = "Deyva_$stamp.dng"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
                put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Deyva")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                // 写不进去就别把 IS_PENDING 置 0：那样相册里会多出一张 0 字节的
                // 可见空图（比留一个隐藏占位还糟）。写失败直接删掉这一行。
                val okWrite = runCatching {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: error("相册写入流打不开")
                }.isSuccess
                if (!okWrite) {
                    runCatching { ctx.contentResolver.delete(uri, null, null) }
                    error("相册写入失败")
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                ctx.contentResolver.update(uri, values, null, null)
                Diagnostics.log("cam", "相册另存 DCIM/Deyva/$name ${bytes.size / 1024}KB")
            }
        } else {
            // Android 9 及以下没有分区存储：写公共目录要额外权限，这里跟 JPEG
            // 一样退到私有目录，卷里照样有这份 DNG。
            val dir = File(ctx.filesDir, "negatives").apply { mkdirs() }
            File(dir, name).writeBytes(bytes)
        }
    }.onFailure {
        Diagnostics.notice(ctx, "RAW 已存入本卷，系统相册写入失败", "cam")
    }
}

/** 按 JPEG 里的 EXIF 方向把位图转正（HEIF 重编码前必须先做这一步）。 */
private fun uprightByExif(bmp: Bitmap, jpeg: ByteArray): Bitmap {
    val o = runCatching {
        val ex = android.media.ExifInterface(java.io.ByteArrayInputStream(jpeg))
        ex.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
    }.getOrDefault(1)
    val m = Matrix()
    when (o) {
        6 -> m.postRotate(90f)
        3 -> m.postRotate(180f)
        8 -> m.postRotate(270f)
        2 -> m.postScale(-1f, 1f)
        4 -> { m.postRotate(180f); m.postScale(-1f, 1f) }
        5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }
        7 -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        else -> return bmp
    }
    val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    if (out !== bmp) bmp.recycle()
    return out
}


/**
 * 胶卷的英文短名（r139）。
 *
 * `Variants.label` 是给人看的（"Portra 800 · Push 1 增感"、"Portra 160NC · 自然色"），
 * 挂在 52dp 圆键下面只有 8.5sp 那么宽 —— 中文后缀一定被截成一坨省略号。
 * 这里只留型号本身：取 " · " 之前的部分，增感写成 P1/P2（这是暗房和片盒上的写法）。
 */
private fun filmCaptionEn(label: String): String {
    val head = label.substringBefore(" · ").trim()
    val tail = label.substringAfter(" · ", "").trim()
    if (tail.isEmpty()) return head
    val push = Regex("Push\\s*(\\d)", RegexOption.IGNORE_CASE).find(tail)?.groupValues?.get(1)
    return if (push != null) "$head P$push" else head
}

/**
 * 机身姿态：用重力方向判"屏幕该往哪边摆"。
 *
 * 相机页把 Activity 锁成横屏（SENSOR_LANDSCAPE）。这种窗口里 `display.rotation`
 * 不一定可靠 —— 有些 ROM 报的是"窗口请求的方向"，横着拿也是 0。按
 * `传感器安装角 − 屏幕旋转` 一算，一幅横的画面就会被再转 90°，取景器里就是
 * "整幅画面侧躺"，而照片、UI 全是正的。
 *
 * 重力不会撒谎：`|ax| > |ay|` 就说明机身横着，横着就只可能是 90/270。
 * 这里**只在两者矛盾时**采用重力结论 —— display.rotation 正常时一个字都不动，
 * 免得又把本来对的机型改坏。
 */
private object DevicePosture {

    /** 机身是否横着。null = 还没收到样本。 */
    @Volatile private var sideways: Boolean? = null

    /**
     * 横着时哪一端朝上。
     *
     * [r171.9.9 修复] 原来写的是 `ax < 0`，注释也跟着说反了。Android 加速度计
     * 在静止时报告的是**支撑力方向**：手机左侧朝上、右侧压在桌面时，重力沿
     * +X（屏幕右）方向拉，加速度计读数 ax ≈ +9.8 —— 所以 ax > 0 才是
     * "左边缘朝上"。原来判反，横持这一端算出 270° 而非 90°，
     * `imageRotation = 传感器角90 − 270 = 180` —— 拍出来的照片整整倒转 180°。
     */
    @Volatile private var leftEdgeUp = true

    /** 机身是不是倒过来（顶部朝下）。 */
    @Volatile private var upsideDown = false

    /**
     * 最近一次判定出来的**屏幕旋转角**（0/90/180/270）。
     *
     * 水平仪要用它把重力换算到屏幕轴上 —— 这个值与"窗口怎么摆"是同一件事，
     * 各算一份迟早对不上。
     */
    @Volatile var rotation: Int = 0
        private set

    /** 候选角与它第一次出现的时间：角要稳住 180ms 才认，防止斜到 45° 时来回抖。 */
    private var cand = -1
    private var candAt = 0L

    private var reg: android.hardware.SensorManager? = null
    private var listener: android.hardware.SensorEventListener? = null

    fun watch(ctx: Context) {
        if (listener != null) return
        val sm = ctx.getSystemService(android.hardware.SensorManager::class.java) ?: return
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val ax = e.values[0]
                val ay = e.values[1]
                val az = e.values[2]
                // 平放时重力几乎全压在 z 上，"横竖"没有意义，保持上一次的结论
                if (abs(az) > 7.2f) return
                sideways = abs(ax) > abs(ay) * 1.15f
                leftEdgeUp = ax > 0f   // [r171.9.9] ax>0 = 左边缘朝上（见字段注释）
                upsideDown = !sideways!! && ay < 0f
                // 候选角：先算出来，稳住 180ms 再提交。
                val c = when {
                    sideways!! -> if (leftEdgeUp) 90 else 270
                    upsideDown -> 180
                    else -> 0
                }
                val now = e.timestamp / 1_000_000L
                if (c != cand) { cand = c; candAt = now; return }
                if (now - candAt > 180 && rotation != c) rotation = c
            }

            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) = Unit
        }
        sm.registerListener(l, acc, android.hardware.SensorManager.SENSOR_DELAY_UI)
        reg = sm
        listener = l
    }

    fun stop() {
        listener?.let { reg?.unregisterListener(it) }
        listener = null
        reg = null
        sideways = null
        upsideDown = false
        cand = -1
        rotation = 0
    }

    /**
     * 取景要转多少度。
     *
     * [shown] 是窗口系统报的旋转角，**只当没有重力样本时的兜底**。
     *
     * 为什么不再信它（r139）：相机页锁竖屏之后，窗口系统报的角与本机真实姿态
     * 会脱钩 —— 有些 ROM 在锁定的窗口里一直报 0，有些（MIUI 上实测过）会停在
     * 上一次横屏的 90。而这个角在公式里是**被减数**：报 90 时后摄正好抵消
     * （前摄 90、后摄 90、差值为 0），看起来一切正常 —— 但前摄的安装角通常是
     * 270，减掉 90 就是 180，**只有前摄上下颠倒**。用户报的"前置摄像头是倒转
     * 过来的"就是这个。
     *
     * 重力不会撒谎，所以这里改成以重力为准：横着看 |ax|，竖着看 ay 的符号
     * （顶部朝上 / 倒过来），俯仰角不参与。
     */
    fun resolve(shown: Int): Int {
        if (sideways == null) return shown
        return rotation
    }
}

/**
 * 拍照落盘的进程级作用域（r148.4）。
 *
 * 原来 `cam.onJpeg` / `cam.onDng` 里用的是 `rememberCoroutineScope()`：那个 scope 的
 * 生命周期就是 CameraScreen 这次 composition。按下快门之后马上返回上一页，composition
 * 消失 → 协程被取消 → `encodeNegative` 没跑完、`writeBytes` 根本没执行，**这一张底片
 * 就凭空消失了**，而且界面已经卸载，连"写入失败"都弹不出来。
 *
 * 拍完一张就返回是这个页面最常见的用法，所以它必须活得比页面长。用 SupervisorJob
 * 保证一张写失败不会连带取消其他张；里面的 UI 反馈仍然走 `gl.post { }`，页面没了
 * 就是没人看，不影响文件落盘。
 */
private val saveScope = kotlinx.coroutines.CoroutineScope(
    kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
)

/**
 * 相机顶栏图标的开启态刻线（r171.9.90）。
 *
 * 顶栏七个图标此前只靠颜色区分开关，近黑底上几枚细线图标（测光 / 预览引擎 /
 * 对焦峰值）的琥珀色和灰色差别很轻，一眼扫过去分不清哪个开着。现在给开启态
 * 在图标正下方补一条 12dp 的细刻线：不套容器、不加圆圈，与整机的发丝线语言一致。
 */
private fun Modifier.camTopMark(active: Boolean, color: Color): Modifier = this.drawWithContent {
    drawContent()
    if (active) {
        val w = 12.dp.toPx()
        val y = size.height - 2.dp.toPx()
        drawLine(color, Offset(size.width / 2f - w / 2f, y),
            Offset(size.width / 2f + w / 2f, y), 1.5.dp.toPx(), StrokeCap.Round)
    }
}
