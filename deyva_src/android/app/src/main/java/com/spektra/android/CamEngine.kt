package com.spektra.android

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.graphics.Rect
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.hardware.display.DisplayManager
import android.util.Range
import android.util.Size
import android.view.Display
import android.view.Surface
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max

/**
 * Camera2 会话层。**只管一件事：把一颗镜头的画面稳定地送到 Surface 上，并接受参数。**
 *
 * ## 换镜头为什么不是"关掉重开"
 *
 * 同一台逻辑相机下的几颗子镜头共用一次 `openCamera`。换档时只重建会话、换
 * `setPhysicalCameraId` 的绑定，设备始终开着 —— sensor 不断电，AE/AWB 的收敛状态
 * 留在 HAL 里，画面在几十毫秒内接上，不会出现"黑一下再慢慢变绿"。
 *
 * 只有换朝向、或者新镜头的逻辑相机 id 变了，才真的关设备重开。
 *
 * ## 白平衡为什么会变绿（以及这里怎么防）
 *
 * 两个原因，都必须堵住：
 *
 *  1. **请求模板的默认值**。旧实现用 `TEMPLATE_MANUAL` 表达手动，它的
 *     `CONTROL_AWB_MODE` 默认是 **OFF**，部分 HAL 还会直接不出帧。现在统一走
 *     `TEMPLATE_PREVIEW`，手动参数显式写进常驻 builder；AWB_MODE 每一次都下发。
 *  2. **新 sensor 的前几帧本来就没收敛**。这段由界面的冻结帧盖住，见 [CameraScreen]。
 *
 * 另外 `AWB_LOCK` 恒为 false：它只该在录像时锁白平衡，绝不该跟着 AE 锁走。
 */
class CamEngine(private val ctx: Context) {

    private companion object {
        /**
         * 会话配好之后多久还没有收到**任何一帧** capture result，就认定"配上了但不出图"。
         *
         * 1.5 s 是取景器能容忍的上限：正常机型首帧在 100~400 ms 内到。等得再久，
         * 用户看到的就是一块黑玻璃，而他不会去看日志。
         */
        const val FIRST_FRAME_TIMEOUT_MS = 1500L

        /** 最多降三档：不挂 RAW → 不绑子相机 → 常规像素档。再不行就明确报错。 */
        const val MAX_DEGRADE = 3

        /** 预览快门上限：手动拨到 1 s 时预览流会卡死甚至黑屏，拍照仍用完整快门。 */
        const val MAX_PREVIEW_EXPOSURE_TIME = 66_000_000L
    }

    data class Reading(val iso: Int, val shutterNs: Long, val diopter: Float, val awbState: Int)

    var onScan: ((CamScan) -> Unit)? = null
    var onCaps: ((CamCaps) -> Unit)? = null
    var onPreviewSize: ((Size) -> Unit)? = null
    /** 真正用于拍照的尺寸（界面右上角标 MP 用）。 */
    var onCaptureSize: ((Size) -> Unit)? = null
    var onReady: ((Size) -> Unit)? = null
    var onFirstFrame: (() -> Unit)? = null
    var onReading: ((Reading) -> Unit)? = null
    /** 取景器实际收到多少帧。看门狗必须同时看 capture result 和 GL 帧，元数据 alone 会骗人。 */
    var onFrameProbe: (() -> Int)? = null
    /** 场景变化导致自动解锁 AE/AF 时通知界面，避免按钮状态和引擎不一致。 */
    var onLockLost: (() -> Unit)? = null
    /** 连拍剩余张数，0 = 不在连拍。 */
    var onBurstCount: ((Int) -> Unit)? = null
    var onJpeg: ((ByteArray, Int, Long) -> Unit)? = null

    // r82.1：照搬 PhotonCamera 1.17.1.1 的 YUV 出图。拍照输出从 HAL JPEG 换成
    // YUV_420_888，native 一次产出 8-bit 照片 + 16-bit JXL 原始底片。
    // 16-bit 底片落盘后由 onRaw16 回调交给上层（供胶片柜导入引擎一）。
    var onRaw16: ((String, Long) -> Unit)? = null
    /** 16-bit 原始底片的暂存目录（与卷柜 _raw 同一层）。 */
    private val raw16Dir: java.io.File = java.io.File(ctx.filesDir, "rolls/_raw16").apply { mkdirs() }
    /** 本次拍照是否走 YUV native 出图；configure 失败时置 false 回退纯 JPEG。 */
    private var useYuvCapture = true
    /** 这台机的 YUV 拍照流是否可用（与当前档位无关，档位切换可恢复）。 */
    private var yuvStreamSupported = true
    /** HAL 偶发全黑 YUV 帧时只自动补拍一次，避免无限重试。 */
    private var yuvBlackRetry = 0
    /** 当前 reader 的实际格式（JPEG 或 YUV_420_888），drain 按它分派。 */
    private var readerFormat = ImageFormat.JPEG
    /** 真 RAW：DNG 字节 + 同一枪的拍号（与 onJpeg 的 ts 相同，用来配对落盘）。 */
    var onDng: ((ByteArray, Long) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    // ---- 线程 ----
    private val thread = HandlerThread("deyva-cam").apply { start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { r -> handler.post(r) }
    private val mgr = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    // ---- 会话 ----
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    /** RAW_SENSOR 那一路。只有 [rawEnabled] 且这颗镜头真能出 RAW 时才存在。 */
    private var rawReader: ImageReader? = null
    private val rawFmt = ImageFormat.RAW_SENSOR
    /** 当前会话里 RAW 那一路的尺寸（null = 这次没开 RAW）。 */
    private var rawStreamSize: Size? = null
    /** 这次把 RAW 输出挂在谁的 characteristics 上（写 DNG 必须用同一个）。 */
    private var rawCharId: String? = null
    /** 最近一次静态拍照的完整结果 —— DngCreator 必须拿它和 Image 配对。 */
    private var lastStillResult: TotalCaptureResult? = null
    /** 这一枪的拍号：JPEG 与 DNG 用它配对（同一个 ts → 同一帧底片）。 */
    private var shotStamp = 0L
    private var burstRemaining = 0
    /** 最近几帧的 TotalCaptureResult，按 SENSOR_TIMESTAMP 索引（RAW 配对用）。 */
    private val resultByTs = LinkedHashMap<Long, TotalCaptureResult>()
    /** RAW 先到、result 后到：把图挂在这里等配对（只留一帧）。 */
    private var pendingRaw: Image? = null
    private var pendingRawTs = 0L
    /** DNG 编码单独一条线程：一张 12MP DNG 要一两百毫秒，不能塞在相机线程里。 */
    private val rawWorker = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "cam-raw").apply { isDaemon = true }
    }
    private var previewSurface: Surface? = null
    /**
     * 当前会话实际绑定的那块 Surface。
     *
     * 与 [previewSurface] 分开：后者是"最近一次交上来的"，后者可能在 EGL 上下文
     * 重建后换了一块新的，而会话还绑在旧的上面。不比较这两个，就会出现
     * 「configure 成功、帧也在出，但输出进了一块没人显示的 Surface」——
     * 症状和不出帧一样：黑屏、无报错。
     */
    private var sessionSurface: Surface? = null
    /** 常驻预览请求 builder。参数只 mutate，不再每次从 TEMPLATE_MANUAL 重建。 */
    private var previewRequestBuilder: CaptureRequest.Builder? = null
    private var openId: String? = null
    private var boundPhysical: String? = null
    private var gen = 0

    // ---- 状态 ----
    var scan: CamScan? = null
        private set
    var lens: Lens? = null
        private set
    var caps: CamCaps? = null
        private set
    var facing: Int = CameraCharacteristics.LENS_FACING_BACK
        private set

    private var aspect = 4f / 3f
    private var maxMp = 0
    private var zoom = 1f
    /** 绑定失败退回逻辑相机时，用变焦比补上这颗镜头的倍率。 */
    private var fallbackFactor = 1f

    /**
     * 当前画面是"裁切放大"出来的，不是这颗镜头原生的。
     *
     * 判据：没有绑定到物理子相机，且补偿倍率 > 1 —— 这时画面是从主摄中心裁出来再放大的，
     * 解析力和进光量都掉一档。取景器上必须标出来，否则用户会以为"长焦怎么这么糊"。
     */
    val isDegraded: Boolean get() = boundPhysical == null && fallbackFactor > 1.001f
    private var evSteps = 0
    private var flashMode = CamFlash.OFF
    private var aeAfLocked = false

    /** 最近一帧预览的 AE 状态。AUTO 闪靠它判断"测光认为要不要补光"。 */
    private var lastAeState = -1
    private var lastIso = 0
    private var lastShutter = 0L
    /** 手电补光进行中：预览请求写 `FLASH_MODE_TORCH`，灯是真的亮着的。 */
    private var torchOn = false
    /** 这一枪的光已经由手电提供，拍照请求里 `FLASH_MODE` 必须写 OFF。 */
    private var lightViaTorch = false
    /** 底片中立：拍照时不加锐化/强降噪，把成像交给冲洗引擎。 */
    private var engineFit = true
    /** RAW：这次会话多挂一路 RAW_SENSOR 输出。 */
    private var rawEnabled = false
    /** 这颗镜头（按逻辑相机判定）有没有灯。绑物理子头时不能只看子头的上报。 */
    private var flashCapable = false

    private var manualExposure = false
    private var iso = 400
    private var shutterNs = 1_000_000_000L / 125
    private var manualFocus = false
    private var diopter = 0f
    private var awbMode = CaptureRequest.CONTROL_AWB_MODE_AUTO
    /** 手动色温（K）。0 = 用 AWB 预设；>0 时按 Photon 的 RGGB 增益下发。 */
    private var awbKelvin = 0

    private var afRegion: MeteringRectangle? = null
    private var aeRegion: MeteringRectangle? = null

    /**
     * 测光模式（r139）：0 矩阵 1 中央重点 2 点测光。
     *
     * Camera2 没有"测光模式"这个开关，能做的是 **AE 区域**：给一块矩形、权重拉满，
     * HAL 就只按那块算曝光。所以三档就是三个区域大小 ——
     *
     *   · 矩阵：不给区域（`null`），交回厂商默认的全画面加权；
     *   · 中央重点：画面中间 55% 的方框；
     *   · 点测光：中间 16% 的小框（和点按对焦那块一样大）。
     *
     * 点按对焦时临时盖一块更小的 AE 区域（[focusAt]），2 秒后自动回到这里的模式。
     */
    @Volatile private var meterMode = 0
    /** 高光优先：取景器每 550 ms 报上来的最亮点，0..1 屏幕坐标。 */
    private var highlightX = 0.5f
    private var highlightY = 0.5f
    private var highlightReady = false

    fun setHighlightPoint(x: Float, y: Float) {
        handler.post {
            if (!highlightReady) { highlightX = x; highlightY = y; highlightReady = true }
            else {
                highlightX = highlightX * 0.72f + x * 0.28f
                highlightY = highlightY * 0.72f + y * 0.28f
            }
            if (meterMode == 3) applyRepeating()
        }
    }

    // 对焦锁定后的场景变化检测：曝光乘积或焦距跳变连续 3 帧异常才解锁。
    private var focusRefIso = 0
    private var focusRefExposure = 0L
    private var focusRefDistance = 0f
    private var focusSettleFrames = 0
    private var sceneChangeFrames = 0

    // 能力表：照搬 PhotonCamera Camera2Controller，所有请求字段先问"这台机支持吗"
    private var availableAfModes: IntArray = intArrayOf()
    private var availableAeModes: IntArray = intArrayOf()
    private var availableEdgeModes: IntArray = intArrayOf()
    private var availableNoiseReductionModes: IntArray = intArrayOf()
    private var availableAberrationModes: IntArray = intArrayOf()
    private var availableShadingModes: IntArray = intArrayOf()
    private var availableHotPixelModes: IntArray = intArrayOf()
    private var availableDistortionModes: IntArray = intArrayOf()
    private var availableVideoStabModes: IntArray = intArrayOf()
    private var maxAfRegions = 0
    private var maxAeRegions = 0
    private var focusDistanceKeyAvailable = false

    /** 点按对焦的一次性触发：本帧 START，下一帧必须 IDLE，否则某些 HAL 卡住不复焦。 */
    private var afTriggerPending = false
    private var afRegionUntil = 0L

    /** 照搬上游 Camera2Controller.resolveAutoFocusMode：不硬写不支持的模式。 */
    private fun resolveAfMode(): Int {
        if (availableAfModes.isEmpty()) return CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        return intArrayOf(
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
            CaptureRequest.CONTROL_AF_MODE_AUTO,
            CaptureRequest.CONTROL_AF_MODE_OFF,
        ).firstOrNull { it in availableAfModes } ?: availableAfModes.first()
    }

    /** 照搬上游 Camera2Controller.selectBestMode：按偏好逐级降级，都不支持就不下发。 */
    private fun selectBestMode(available: IntArray, vararg preferred: Int): Int? =
        preferred.firstOrNull { it in available }

    private fun hasRenderedFrames(): Boolean = (onFrameProbe?.invoke() ?: 0) > 0

    fun setMeterMode(mode: Int) {
        handler.post {
            val m = mode.coerceIn(0, 3)
            if (meterMode != m) { meterMode = m; applyRepeating() }
        }
    }

    /** 当前测光模式对应的 AE 区域；矩阵测光返回 null（= 不指定）。 */
    private fun meterRegion(): MeteringRectangle? {
        val rect = caps?.activeArray ?: return null
        val f = when (meterMode) {
            1 -> 0.55f
            2 -> 0.16f
            3 -> 0.08f
            else -> return null
        }
        val w = (rect.width() * f).toInt().coerceAtLeast(24)
        val h = (rect.height() * f).toInt().coerceAtLeast(24)
        val cx: Int
        val cy: Int
        if (meterMode == 3 && highlightReady) {
            val deg = ((lens?.sensorOrientation ?: 90) - displayRotation + 360) % 360
            val (nx, ny) = when (deg) {
                90 -> highlightY to (1f - highlightX)
                180 -> (1f - highlightX) to (1f - highlightY)
                270 -> (1f - highlightY) to highlightX
                else -> highlightX to highlightY
            }
            val fx = if (facing == CameraCharacteristics.LENS_FACING_FRONT) 1f - nx else nx
            cx = (rect.left + fx * rect.width()).toInt()
            cy = (rect.top + ny * rect.height()).toInt()
        } else {
            cx = rect.centerX()
            cy = rect.centerY()
        }
        return MeteringRectangle(
            Rect(
                (cx - w / 2).coerceIn(rect.left, rect.right - w),
                (cy - h / 2).coerceIn(rect.top, rect.bottom - h),
                (cx - w / 2).coerceIn(rect.left, rect.right - w) + w,
                (cy - h / 2).coerceIn(rect.top, rect.bottom - h) + h,
            ),
            MeteringRectangle.METERING_WEIGHT_MAX,
        )
    }

    /** JPEG 质量（70–100）。默认 100 —— 这是"像素够不够"的一半，另一半是尺寸。 */
    private var jpegQuality = 100

    /**
     * 长焦下**提高预览帧率**（默认开）。
     *
     * 果冻效应的根源是传感器逐行读出：一帧要从上读到下，机身在这段时间里动了，
     * 上下的曝光时刻就不同 —— 画面被"剪"斜。长焦把这点动放大了三到四倍，所以
     * 同一台机器主摄看不出、换上 3× 就很明显。
     *
     * 应用层没法直接改读出速度，能改的是**让 HAL 换一种 sensor 模式**：
     * 请求 60 fps 的 `AE_TARGET_FPS_RANGE`，HAL 必须挑一个能在 16.7 ms 出帧的模式，
     * 通常就是 binned / 更快的读出，斜切跟着减半。
     *
     * 代价是 50 Hz 光源下可能出现横带（60 fps 与 50 Hz 拍不上）。所以给一个开关，
     * 室内灯下觉得有带就关掉。
     */
    private var teleSmooth = true

    private var enabledTweaks: Set<String> = emptySet()
    private var tweaks: List<CamVendor.Tweak> = emptyList()

    private var awaitingFirstFrame = false
    private var lastReadingAt = 0L
    private var applyScheduled = false
    private var firstFrameAt = 0L
    private var displayRotation = 0

    /**
     * 这次会话到底有没有收到过任何一帧（capture result）。
     *
     * 与 [awaitingFirstFrame] 分开：后者管的是"AWB 收敛了没"（界面用它撤掉冻结帧），
     * 这里管的是"相机到底还在不在出图"。配置成功但 HAL 一帧都不给，是
     * configure 阶段看不出来的 —— 只有这个字段能发现，见 [armWatchdog]。
     */
    private var sawResult = false
    /** 已经降了几档（0 = 用户/默认选的那套配置）。 */
    private var degradeLevel = 0
    /** 首帧看门狗。收到首帧、重建会话、关闭相机时都要撤掉。 */
    private var watchdog: Runnable? = null
    /**
     * 本次会话允许挂 RAW。
     *
     * 与 [rawEnabled] 分开：[rawEnabled] 是**用户意图**，这个是**这次能不能挂**。
     * 降级时只关这个，用户的开关不动 —— 否则"为了出图把 RAW 关了"会被回写成设置，
     * 用户下次进来发现 RAW 自己关了。
     */
    private var allowRaw = true

    /** 最近一次成功下发的方案，用来判断"这次能不能只重建会话"。 */
    private var lastPreviewSize: Size? = null
    private var lastCaptureSize: Size? = null

    // ================================================================ 对外

    fun rescan() {
        handler.post {
            scan = runCatching { CamProbe.scan(ctx) }.getOrNull()
            onScan?.invoke(scan ?: return@post)
        }
    }

    fun start(surface: Surface) {
        handler.post {
            previewSurface = surface
            if (scan == null) {
                scan = runCatching { CamProbe.scan(ctx) }.getOrNull()
                val s = scan
                if (s == null || s.lenses.isEmpty()) {
                    onError?.invoke("这台设备没有可用的相机")
                    return@post
                }
                onScan?.invoke(s)
                facing = if (s.of(facing).isEmpty()) {
                    s.lenses.first().facing
                } else facing
                val target = s.base(facing) ?: s.lenses.first()
                openLens(target)
            } else {
                lens?.let { openLens(it) } ?: run {
                    val s = scan ?: return@post
                    openLens(s.base(facing) ?: s.lenses.first())
                }
            }
        }
    }

    fun stop() {
        handler.post {
            gen++
            closeSession()
            closeDevice()
        }
    }

    fun release() {
        handler.post {
            gen++
            closeSession()
            closeDevice()
            thread.quitSafely()
        }
    }

    fun switchFacing() {
        handler.post {
            val s = scan ?: return@post
            val next = if (facing == CameraCharacteristics.LENS_FACING_BACK)
                CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            if (s.of(next).isEmpty()) return@post
            facing = next
            val target = s.base(next) ?: return@post
            openLens(target)
        }
    }

    fun selectLens(target: Lens) {
        handler.post {
            // 朝向必须跟着镜头走。照片方向（`imageRotation`）与"下一颗是哪面"都读
            // `facing`；只换镜头不换它，跨朝向选镜之后拍出来的 EXIF 方向就是反的。
            facing = target.facing
            openLens(target)
        }
    }

    fun setAspect(a: Float, mp: Int) {
        handler.post {
            val changed = abs(aspect - a) > 0.001f || maxMp != mp
            aspect = a
            maxMp = mp
            if (changed) lens?.let { openLens(it, force = true) }
        }
    }

    fun setZoom(z: Float) {
        handler.post {
            zoom = z.coerceIn(0.5f, max(1f, lens?.maxZoom ?: 8f))
            scheduleApply()
        }
    }

    /** r163：读引擎当前的真实倍率 —— 捏合时用它累乘，避免 Compose state 过期。 */
    fun currentZoom(): Float = zoom

    fun setEv(steps: Int) {
        handler.post { evSteps = steps; scheduleApply() }
    }

    fun setFlash(mode: Int) {
        handler.post { flashMode = mode; scheduleApply() }
    }

    /** 底片中立：拍照请求里关掉锐化 / 强降噪 / 场景模式。见 [fill]。 */
    fun setEngineFit(on: Boolean) {
        handler.post { engineFit = on }
    }

    fun setQuality(q: Int) {
        handler.post { jpegQuality = q.coerceIn(70, 100) }
    }

    /** 长焦防果冻（提高预览帧率）。见 [teleSmooth]。 */
    fun setTeleSmooth(on: Boolean) {
        handler.post { if (teleSmooth != on) { teleSmooth = on; scheduleApply() } }
    }

    /** 这台机器（当前这颗镜头）有没有闪光灯。界面据此决定拨杆是否可用。 */
    fun flashAvailable(): Boolean = lens?.hasFlash == true

    /**
     * 界面用的闪光可用性。
     *
     * 不只看当前这颗 lens 的 `FLASH_INFO_AVAILABLE`：绑到物理子相机时那颗 sensor 常常
     * 压根不上报这一位（它只是颗 sensor，灯挂在逻辑相机上），照着它把拨杆画灰，用户
     * 看到的就是"闪光灯不可用"。这里以**逻辑相机**为准再确认一次。
     */
    fun flashReady(): Boolean = flashCapable

    /**
     * 这颗镜头能不能**真的**出 RAW。
     *
     * 判据是 `REQUEST_AVAILABLE_CAPABILITIES` 里有 `RAW`，并且
     * `SCALER_STREAM_CONFIGURATION_MAP` 给得出 `RAW_SENSOR` 的尺寸 ——
     * 两个条件缺一不可。只查前者，有些机器会报"支持 RAW"却给不出尺寸；
     * 只查后者，等于把别处借来的尺寸当成自己的。
     */
    fun rawCapable(): Boolean = rawSizeOf(lens) != null

    /**
     * 开/关 RAW。RAW 是会话级的（要多挂一路 ImageReader 输出），所以变更必须重建会话；
     * 这里只记下意图，由 [restartSession] 去重建。
     */
    fun setRaw(on: Boolean) {
        handler.post {
            if (rawEnabled == on) return@post
            rawEnabled = on
            // 用户主动开 RAW = 明确表示要重新尝试，降级留下的"本次不挂"要撤掉。
            if (on) allowRaw = true
            if (!on) {
                runCatching { rawReader?.close() }
                rawReader = null
                rawStreamSize = null
            }
            restartSession()
        }
    }

    /**
     * 找 RAW 的出处：返回「该用谁的 characteristics」+「RAW_SENSOR 尺寸」。
     *
     * 顺序很重要。绑到物理子头时先查子头 —— 真出了 RAW 就必须用它的 characteristics
     * 去写 DNG（黑电平、CFA 排布都是子头的）。但绝大多数机器的 RAW 能力只在**逻辑**
     * 相机上声明，子头返回 null，于是上一版直接把 RAW 判成"不支持"、开关变灰，
     * 用户开不了 RAW，导出的当然只有 JPG。所以查不到子头就回退逻辑相机：
     * 逻辑相机本来就是把这块 sensor 包起来的那个，Bayer 数据还是同一块芯片的。
     */
    private fun rawSpec(l: Lens?): Pair<String, Size>? {
        if (l == null) return null
        for (id in listOfNotNull(l.physicalId, l.openId).distinct()) {
            val ch = runCatching { mgr.getCameraCharacteristics(id) }.getOrNull() ?: continue
            val c = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: continue
            if (!c.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)) continue
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: continue
            val size = runCatching {
                map.getOutputSizes(rawFmt)?.maxByOrNull { it.width.toLong() * it.height }
            }.getOrNull() ?: continue
            return id to size
        }
        return null
    }

    private fun rawSizeOf(l: Lens?): Size? = rawSpec(l)?.second

    /** 用当前预览面与尺寸把会话重建一次（切 RAW 用）。 */
    private fun restartSession() {
        val s = previewSurface ?: return
        val pv = lastPreviewSize ?: return
        val cap = lastCaptureSize ?: return
        val dev = device ?: return
        gen++
        val g = gen
        closeSession()
        if (dev === device) createSession(s, pv, cap, g, 0)
    }

    fun setLock(locked: Boolean) {
        handler.post {
            aeAfLocked = locked
            if (!locked) {
                afRegion = null
                aeRegion = null
                afTriggerPending = false
            }
            scheduleApply()
        }
    }

    fun setManualExposure(on: Boolean, isoValue: Int, shutter: Long) {
        handler.post {
            manualExposure = on
            iso = isoValue
            shutterNs = shutter
            scheduleApply()
        }
    }

    fun setManualFocus(on: Boolean, diopterValue: Float) {
        handler.post {
            manualFocus = on
            diopter = diopterValue
            scheduleApply()
        }
    }

    fun setAwbMode(mode: Int) {
        handler.post { awbMode = mode; awbKelvin = 0; scheduleApply() }
    }

    /**
     * 手动色温（2000–10000K）。照搬 PhotonCamera 的 setAwbTemperature：
     * 设备支持手动 WB 时用 Tanner Helland 的 RGGB 增益；否则回退到最接近的 AWB 预设。
     */
    fun setAwbTemperature(kelvin: Int) {
        handler.post {
            awbKelvin = kelvin.coerceIn(2000, 10000)
            awbMode = CaptureRequest.CONTROL_AWB_MODE_OFF
            scheduleApply()
        }
    }

    /**
     * 点按对焦测光。坐标是 0..1（原点左上）。
     *
     * 照搬 PhotonCamera Camera2Controller.focusOnPoint：
     *  · 屏幕坐标按 SENSOR_ORIENTATION 与屏幕旋转映射到传感器坐标系，前摄水平翻转；
     *  · AF 区域固定 10% 传感器宽度，不随测光模式变；
     *  · 切到 CONTROL_AF_MODE_AUTO 并发一次 CONTROL_AF_TRIGGER_START（下一帧复位 IDLE）
     *    —— 只改 AF_REGIONS 而不发触发，很多 HAL 在连续对焦下根本不重新对焦；
     *  · 锁定（长按 AE/AF 锁）时区域保留到解锁，否则 2.2 s 后交还连续对焦。
     */
    fun focusAt(nx: Float, ny: Float) {
        handler.post {
            val c = caps ?: return@post
            val rect = c.activeArray ?: return@post
            val deg = ((lens?.sensorOrientation ?: 90) - displayRotation + 360) % 360
            val (rx, ry) = when (deg) {
                90 -> ny to (1f - nx)
                180 -> (1f - nx) to (1f - ny)
                270 -> (1f - ny) to nx
                else -> nx to ny
            }
            val fx = if (facing == CameraCharacteristics.LENS_FACING_FRONT) 1f - rx else rx
            val fy = ry
            val cx = (rect.left + fx.coerceIn(0f, 1f) * rect.width()).toInt()
            val cy = (rect.top + fy.coerceIn(0f, 1f) * rect.height()).toInt()

            fun box(fraction: Float): MeteringRectangle {
                val w = (rect.width() * fraction).toInt().coerceAtLeast(16)
                val h = (rect.height() * fraction).toInt().coerceAtLeast(16)
                val l = (cx - w / 2).coerceIn(rect.left, rect.right - w)
                val t = (cy - h / 2).coerceIn(rect.top, rect.bottom - h)
                return MeteringRectangle(Rect(l, t, l + w, t + h), MeteringRectangle.METERING_WEIGHT_MAX)
            }

            afRegion = box(0.1f)
            // 矩阵测光下点按只改变对焦点，AE 区域保持全屏平均（上游同口径）
            aeRegion = if (meterMode == 0) MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX)
            else box(when (meterMode) { 2 -> 0.03f; 1 -> 0.2f; 3 -> 0.08f; else -> 0.1f })
            afTriggerPending = true
            afRegionUntil = System.currentTimeMillis() + 2200
            applyRepeating()
            if (!aeAfLocked) {
                handler.postDelayed({
                    if (!aeAfLocked && System.currentTimeMillis() >= afRegionUntil) {
                        afRegion = null
                        aeRegion = null
                        afTriggerPending = false
                        applyRepeating()
                    }
                }, 2200)
            }
        }
    }

    fun clearFocusRegion() {
        handler.post {
            afRegion = null
            aeRegion = null
            afTriggerPending = false
            applyRepeating()
        }
    }

    fun setTweaks(enabled: Set<String>) {
        handler.post {
            if (enabledTweaks == enabled) return@post
            val touched = (enabledTweaks - enabled) + (enabled - enabledTweaks)
            enabledTweaks = enabled
            // 私有参数分两类：进 capture request 的立刻生效；进 session 的必须重建会话。
            val needRebuild = tweaks.any { it.session && it.id in touched }
            if (needRebuild) lens?.let { openLens(it, force = true) } else applyRepeating()
        }
    }

    fun takePicture() {
        handler.post { doCapture() }
    }

    /** 高速连拍：只出 JPEG，不挂 RAW，避免多缓冲把 HAL 拖死。 */
    fun startBurst(count: Int) {
        handler.post {
            val n = count.coerceIn(2, 30)
            burstRemaining = n
            onBurstCount?.invoke(n)
            fireBurst(n)
        }
    }

    fun stopBurst() {
        handler.post { burstRemaining = 0; onBurstCount?.invoke(0) }
    }

    private fun fireBurst(n: Int) {
        val s = session ?: return
        val dev = device ?: return
        val l = lens ?: return
        val base = runCatching {
            dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                reader?.surface?.let { addTarget(it) }
                fill(this, l, forCapture = true)
            }
        }.getOrNull() ?: return
        val requests = List(n) { base.build() }
        Diagnostics.log("cam", "连拍 $n 张 JPEG-only")
        runCatching {
            s.captureBurst(requests, object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    sess: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult,
                ) {
                    lastStillResult = result
                    burstRemaining = (burstRemaining - 1).coerceAtLeast(0)
                    onBurstCount?.invoke(burstRemaining)
                    if (burstRemaining == 0) {
                        Diagnostics.log("cam", "连拍完成 $n 张")
                        applyRepeating()
                    }
                }

                override fun onCaptureFailed(
                    sess: CameraCaptureSession,
                    request: CaptureRequest,
                    failure: CaptureFailure,
                ) {
                    burstRemaining = 0
                    onBurstCount?.invoke(0)
                    Diagnostics.log("cam", "连拍失败：${failure.reason}")
                    onError?.invoke("连拍中断，已恢复预览")
                    applyRepeating()
                }
            }, handler)
        }.onFailure {
            burstRemaining = 0
            onBurstCount?.invoke(0)
            onError?.invoke("连拍启动失败：${it.javaClass.simpleName}")
            applyRepeating()
        }
    }

    fun displayRotation(): Int = displayRotation

    fun setDisplayRotation(deg: Int) {
        displayRotation = ((deg % 360) + 360) % 360
        rotationFromPosture = true
    }

    /** 相机页是否已经用重力推过一次姿态。没有的话（极早期）退回窗口角度。 */
    @Volatile private var rotationFromPosture = false

    /**
     * 拍照需要的图像旋转角（照片要正着存下来）。
     *
     * 两面对**同一条算式**：`传感器安装角 − 屏幕旋转`。
     *
     * 以前前摄写的是 `+`，那是"设备旋转角"（`OrientationEventListener` 的顺时针度数）
     * 的公式；而这里拿到的是 `Display.getRotation()`，它与之互补 ——
     * `屏幕旋转 = 360 − 设备旋转`。两者在竖持（0/180）时结果一样，一横过来就差 180°，
     * 于是"前摄拍出来是倒的"只在横屏出现。r88 起前后摄统一成减号。
     *
     * r139：`rot` 改用 [displayRotation]（由相机页按**重力**每 280ms 推过来），
     * 不再读 `DisplayManager`。相机页锁竖屏之后，窗口的 `display.rotation` 永远是 0，
     * 手机横过来拍时照片就少转 90° —— 也就是"横屏拍出来是歪的"。
     * 重力不会因为窗口锁定而失真，取景和成片现在用的是同一个角。
     */
    fun imageRotation(): Int {
        val o = lens?.sensorOrientation ?: 90
        val rot = if (rotationFromPosture) displayRotation else liveDisplayRotation()
        val deg = (o - rot + 360) % 360
        return (((deg + photoRotationOffset) % 360) + 360) % 360
    }

    /**
     * 用户手动校正的照片方向（0 / 90 / 180 / 270）。默认 0 = 全自动。
     *
     * 存在的理由：个别机型的 `SENSOR_ORIENTATION` 本身就是错的（工程机、外接 USB 摄像头、
     * 某些定制 ROM），公式再怎么算也正不过来。这是最后一道兜底，不是在替公式打补丁。
     */
    @Volatile
    var photoRotationOffset: Int = 0

    /**
     * 现场读屏幕旋转角。
     *
     * 为什么不能只用 [setDisplayRotation] 缓存的那个值：刚把 Activity 锁成横屏的那一瞬间，
     * 窗口还没重新布局，`display.rotation` 仍然是竖屏的 0。谁在这时算一次角度存下来，
     * 拍出来的照片就整整差 90°（横持另一端时差 180°，看着就是"倒过来的"）。
     * r75 的后摄全倒就是这么来的 —— 所以这里每次按下快门都重新读一次。
     */
    private fun liveDisplayRotation(): Int {
        val rot = runCatching {
            val dm = ctx.getSystemService(DisplayManager::class.java)
            val d = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            ((d?.rotation ?: Surface.ROTATION_0) and 3) * 90
        }.getOrDefault(displayRotation)
        displayRotation = rot
        return rot
    }

    // ================================================================ 打开

    /**
     * 打开一颗镜头。
     *
     * @param force 尺寸/画幅变了，必须重建会话；否则同设备换绑只重建会话、不关设备。
     */
    private fun openLens(target: Lens, force: Boolean = false) {
        val s = previewSurface ?: return
        // 换镜头、尺寸变了、或者 **Surface 换了**（EGL 上下文重建后 CamGl 会交一块
        // 新的 SurfaceTexture）都必须重建会话。最后这一条以前没比较：会话继续往
        // 已失效的旧 Surface 上出帧，取景全黑且没有任何报错。
        val sameDevice = device != null && openId == target.openId && !force
        val sameTarget = lens?.key == target.key && boundPhysical == target.physicalId
        if (sameDevice && sameTarget && session != null && sessionSurface === s) return

        lens = target
        // 换镜头是新的起点：降级档位与"这次能不能挂 RAW"都回到默认，
        // 否则在 A 镜头上降过档，切到 B 镜头会莫名其妙地一上来就没有 RAW。
        degradeLevel = 0
        allowRaw = true
        disarmWatchdog()
        // 灯的归属要看得宽一点：多摄机器上灯挂在**其中一颗**（通常是逻辑主摄）身上，
        // 我们正在用的这颗可能是隐藏 id 的物理子头，它的 characteristics 里根本没有
        // FLASH_INFO_AVAILABLE。只要同一朝向里有一颗报了"有灯"，这一面就按有灯算。
        flashCapable = target.hasFlash || runCatching {
            mgr.cameraIdList.any { id ->
                val ch = mgr.getCameraCharacteristics(id)
                ch.get(CameraCharacteristics.LENS_FACING) == target.facing &&
                    ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrDefault(false)
        fallbackFactor = if (target.bindable) target.intrinsicZoom else 1f
        // 绑定了物理子相机时，流尺寸必须**同时**被逻辑相机与子相机接受，
        // 否则会话建不起来（HAL 会在 configure 阶段直接拒）。
        val (previewPool, capturePool) = supportedSizes(target)
        val previewSize = pickPreview(previewPool)
        val captureSize = pickCapture(capturePool)
        lastPreviewSize = previewSize
        lastCaptureSize = captureSize
        onPreviewSize?.invoke(previewSize)

        Diagnostics.log("cam", "打开 ${target.summary} → " +
            (if (target.bindable) "逻辑 ${target.openId} 绑 ${target.physicalId}" else "直开 ${target.openId}") +
            " 预览 ${previewSize.width}×${previewSize.height} 拍照 ${captureSize.width}×${captureSize.height}")

        if (sameDevice && device != null) {
            // 同一个逻辑相机：只重建会话。sensor 不断电，收敛状态保住。
            gen++
            closeSession()
            boundPhysical = target.physicalId
            createSession(s, previewSize, captureSize, gen, 0)
            return
        }

        gen++
        val g = gen
        closeSession()
        closeDevice()
        boundPhysical = target.physicalId

        try {
            mgr.openCamera(target.openId, object : CameraDevice.StateCallback() {
                override fun onOpened(cam: CameraDevice) {
                    if (g != gen) { runCatching { cam.close() }; return }
                    device = cam
                    openId = target.openId
                    createSession(s, previewSize, captureSize, g, 0)
                }

                override fun onDisconnected(cam: CameraDevice) {
                    runCatching { cam.close() }
                    if (g != gen) return
                    device = null
                    onError?.invoke("相机被系统回收，可能被其他应用占用")
                }

                override fun onError(cam: CameraDevice, error: Int) {
                    runCatching { cam.close() }
                    if (g != gen) return
                    device = null
                    CamProbe.blacklistLens(ctx, target.key)
                    onError?.invoke("相机打开失败（错误码 $error），这颗镜头已临时禁用")
                }
            }, handler)
        } catch (e: CameraAccessException) {
            onError?.invoke("没有权限打开相机")
        } catch (t: Throwable) {
            onError?.invoke("相机打开异常：${t.javaClass.simpleName}")
        }
    }

    private fun closeSession() {
        // 会话一断，手电必须跟着灭 —— 否则退出相机、切后台之后那颗 LED 还亮着，
        // 用户只能看着它烧电。这是最不能漏的一步。
        torchOn = false
        lightViaTorch = false
        disarmWatchdog()
        runCatching { session?.close() }
        session = null
        sessionSurface = null
        previewRequestBuilder = null
        runCatching { reader?.close() }
        reader = null
        // 挂住等配对的那帧 RAW 也要还回去：它只在"下一帧 RAW 到来"时才被关，
        // 拍完立刻退出相机/切镜头/重建会话的话，这块 Image（几十 MB 的
        // GraphicBuffer）就一直没人认领 —— reader 关掉之后更不可能被消费。
        runCatching { pendingRaw?.close() }
        pendingRaw = null
        runCatching { rawReader?.close() }
        rawReader = null
        rawStreamSize = null
    }

    private fun closeDevice() {
        runCatching { device?.close() }
        device = null
        openId = null
    }

    // ================================================================ 会话

    /**
     * 组装会话级私有参数。
     *
     * `SessionConfiguration.setSessionParameters` 要的是一份 **CaptureRequest**，里面只该
     * 出现会话级 key。这里刻意用 TEMPLATE_PREVIEW 起底、只写私有键 —— 把普通参数混进来
     * 会让 HAL 以为要改整套方案。
     */
    private fun sessionParameters(dev: CameraDevice): CaptureRequest? {
        val active = tweaks.filter { it.session && it.id in enabledTweaks }
        if (active.isEmpty()) return null
        return runCatching {
            val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            CamVendor.apply(b, active, enabledTweaks)
            b.build()
        }.onFailure {
            Diagnostics.log("cam", "会话参数构造失败：${it.javaClass.simpleName}")
        }.getOrNull()
    }

    private fun createSession(surface: Surface, previewSize: Size, captureSize: Size, g: Int, attempt: Int) {
        val dev = device ?: return
        // 50MP QCFA 全像素档：HAL 虽然接受 8192×6144 的 YUV 流配置，出帧却掉回预览
        // 尺寸（实测 1440×1920）；只有 JPEG(BLOB) 流才吐真正的全像素。12MP 档继续走
        // YUV 的 16-bit JXL + NLM 降噪链。
        useYuvCapture = yuvStreamSupported &&
            captureSize.width.toLong() * captureSize.height <= 16_000_000L
        // 记下这一代会话绑的是哪块 Surface，供 openLens 判断"是不是同一块"。
        sessionSurface = surface
        runCatching { reader?.close() }
        reader = null
        // 挂住等配对的那帧 RAW 也要还回去：它只在"下一帧 RAW 到来"时才被关，
        // 拍完立刻退出相机/切镜头/重建会话的话，这块 Image（几十 MB 的
        // GraphicBuffer）就一直没人认领 —— reader 关掉之后更不可能被消费。
        runCatching { pendingRaw?.close() }
        pendingRaw = null
        runCatching { rawReader?.close() }
        rawReader = null
        rawStreamSize = null
        val physical = boundPhysical
        // 高像素档的 JPEG 单张就能到 30MB，2 张很容易把老机器的可用内存吃穿
        val slots = if (captureSize.width.toLong() * captureSize.height > 24_000_000L) 1 else 2
        // r82.1：照搬 Photon——优先 YUV_420_888 输出，native 出 8-bit 照片 + 16-bit 底片。
        // 有些 HAL 不给出 YUV 拍照流，或高像素档只在 JPEG 里给出（高Pixel 常见于
        // getHighResolutionOutputSizes(JPEG) 而没有对应 YUV 档），必须把 YUV reader
        // 的尺寸限制在 map 真的声明的 YUV 输出尺寸内，否则 configure 直接失败。
        if (useYuvCapture) {
            val yuvSizes = runCatching {
                // openCamera 用的是 openId，流尺寸必须取自 openId 的 characteristics
                val ch = mgr.getCameraCharacteristics(openId ?: "0")
                val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val normal = map?.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
                val high = runCatching {
                    val m = map?.javaClass?.getMethod(
                        "getHighResolutionOutputSizes", Int::class.javaPrimitiveType
                    )
                    @Suppress("UNCHECKED_CAST")
                    (m?.invoke(map, ImageFormat.YUV_420_888) as? Array<Size>)?.toList().orEmpty()
                }.getOrDefault(emptyList())
                // 只认标准 API 的 YUV 尺寸；私有 key 的 50MP 档 HAL 会静默降级
                (normal + high).distinctBy { it.width to it.height }
            }.getOrDefault(emptyList())
            if (yuvSizes.isEmpty()) {
                useYuvCapture = false
                yuvStreamSupported = false
                Diagnostics.log("cam", "这台机没有 YUV 拍照输出，退回 JPEG")
            } else if (captureSize !in yuvSizes) {
                val wantAspect = captureSize.width.toFloat() / captureSize.height
                val moved = yuvSizes.filter {
                    abs(it.width.toFloat() / it.height - wantAspect) / wantAspect < 0.03f
                }.maxByOrNull { it.width.toLong() * it.height }
                    ?: yuvSizes.maxByOrNull { it.width.toLong() * it.height }
                if (moved != null) {
                    Diagnostics.log("cam", "YUV 无 ${captureSize.width}×${captureSize.height}，改用 ${moved.width}×${moved.height}")
                    return createSession(surface, previewSize, moved, g, attempt)
                }
                useYuvCapture = false
                yuvStreamSupported = false
            }
        }
        val fmt = if (useYuvCapture) ImageFormat.YUV_420_888 else ImageFormat.JPEG
        var capReader = runCatching {
            ImageReader.newInstance(captureSize.width, captureSize.height, fmt, slots)
        }.getOrNull()
        if (capReader == null && useYuvCapture) {
            Diagnostics.log("cam", "YUV 拍照流不可用，退回 JPEG 输出")
            useYuvCapture = false
            yuvStreamSupported = false
            capReader = runCatching {
                ImageReader.newInstance(captureSize.width, captureSize.height, ImageFormat.JPEG, slots)
            }.getOrNull()
        }
        if (capReader == null) {
            onError?.invoke("无法创建拍照输出（${captureSize.width}×${captureSize.height}）")
            return
        }
        readerFormat = capReader.imageFormat
        val listener = if (readerFormat == ImageFormat.YUV_420_888) { r: ImageReader -> drainYuv(r, g) }
                       else { r: ImageReader -> drainJpeg(r, g) }
        capReader.setOnImageAvailableListener(listener, handler)
        reader = capReader
        Diagnostics.log("cam", "拍照输出格式=${if (readerFormat == ImageFormat.YUV_420_888) "YUV" else "JPEG"}")

        // ---- RAW 那一路 ----
        //
        // 只在"用户要 RAW + 这颗镜头真给得出 RAW_SENSOR 尺寸"时才挂。多挂一路输出
        // 不是免费的：一部分机器（尤其是开了高像素档、或绑了物理子头时）会直接
        // configure 失败。那种情况在下面的 onConfigureFailed 里退回 JPEG-only 重试，
        // 并且明确告诉用户 —— 而不是让快门变成一个坏掉的按钮。
        runCatching { rawReader?.close() }
        rawReader = null
        rawStreamSize = null
        val rawPair = if (rawEnabled && allowRaw) rawSpec(lens) else null
        if (rawPair != null) {
            val rs = rawPair.second
            rawCharId = rawPair.first
            // 每块 RAW 缓冲是 宽×高×2 字节：12MP 约 24MB，够用；但有的机器把
            // RAW 报到全幅 48MP（96MB/块），两块就是两百兆 —— 那种情况只留一块。
            val rawSlots = if (rs.width.toLong() * rs.height > 30_000_000L) 1 else 2
            val rr = runCatching {
                ImageReader.newInstance(rs.width, rs.height, rawFmt, rawSlots)
            }.getOrNull()
            if (rr != null) {
                rr.setOnImageAvailableListener({ r -> drainRaw(r, g) }, handler)
                rawReader = rr
                rawStreamSize = rs
                Diagnostics.log("cam", "RAW 输出 ${rs.width}×${rs.height}")
            } else {
                Diagnostics.log("cam", "RAW 输出创建失败，本次只出 JPEG")
            }
        }

        val configs = ArrayList<OutputConfiguration>(2)
        val pv = OutputConfiguration(surface)
        val cap = OutputConfiguration(capReader.surface)
        if (physical != null) {
            val ok = runCatching {
                pv.setPhysicalCameraId(physical)
                cap.setPhysicalCameraId(physical)
                true
            }.getOrDefault(false)
            if (!ok) {
                Diagnostics.log("cam", "子相机 $physical 不接受绑定，退回逻辑相机 + 变焦比")
                boundPhysical = null
                // 绑定失败才需要靠数字变焦补上这颗镜头的倍率（HAL 给的是广角画面）
                fallbackFactor = lens?.intrinsicZoom ?: 1f
            } else {
                // 绑定成功 = 画面本来就来自这颗 sensor，倍率已经"物理"拿到手上了。
                // 再乘一次 intrinsicZoom 就是在一张 3× 的画面里再裁 3× —— 只剩中心
                // 九分之一的像素，看着就是"糊成一团"。这一步以前漏了。
                fallbackFactor = 1f
            }
        } else {
            // 没绑子相机 = 画面来自逻辑相机。这颗镜头**本该绑定却绑不上**（configure
            // 被拒退回、或首帧看门狗降级②）时，必须用数字变焦补上它的倍率：否则界面
            // 写着 3×、画面是广角，连 isDegraded 那行"裁切放大"也不会亮。
            // 本来就不需要绑定的镜头（独摄机型，physicalId 为空）倍率就是 1。
            //
            // 这一段以前无条件写 1f，把上面 openLens 与"绑定失败"分支刚算好的倍率
            // 又抹掉了 —— 降级②和 configure 退回这两条路上，长焦都会静默变广角。
            fallbackFactor = if (lens?.bindable == true) (lens?.intrinsicZoom ?: 1f) else 1f
        }
        configs += pv
        configs += cap
        val rawSurf = rawReader?.surface
        if (rawSurf != null) {
            val rc = OutputConfiguration(rawSurf)
            if (physical != null) runCatching { rc.setPhysicalCameraId(physical) }
            configs += rc
        }

        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(cs: CameraCaptureSession) {
                if (g != gen) { runCatching { cs.close() }; return }
                session = cs
                val c = buildCaps(previewSize)
                caps = c
                tweaks = runCatching {
                    val ch = runCatching { mgr.getCameraCharacteristics(lens?.physicalId ?: openId ?: "0") }
                        .getOrNull()
                    if (ch != null) CamVendor.tweaks(ch) else emptyList()
                }.getOrDefault(emptyList())
                onCaps?.invoke(c)
                if (boundPhysical != null) fallbackFactor = 1f
                // 常驻 builder：surface 只 addTarget 一次；后续参数只 mutate 再下发。
                previewRequestBuilder = runCatching {
                    dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                }.getOrNull()?.also { it.addTarget(surface) }
                awaitingFirstFrame = true
                firstFrameAt = System.currentTimeMillis()
                sawResult = false
                armWatchdog(g, surface, previewSize, captureSize)
                applyRepeating()
                lastCaptureSize = captureSize
                onCaptureSize?.invoke(captureSize)
                onReady?.invoke(previewSize)
                Diagnostics.log("cam", "会话就绪 ${previewSize.width}×${previewSize.height} " +
                    "拍照 ${captureSize.width}×${captureSize.height} 绑定=${physical ?: "无"} 代次=$g")
            }

            override fun onConfigureFailed(cs: CameraCaptureSession) {
                if (g != gen) return
                Diagnostics.log("cam", "会话配置失败 绑定=${physical ?: "无"} 尺寸=${captureSize.width}x${captureSize.height}")
                // RAW 先退：多挂一路输出是最容易被 HAL 拒的那一项。退了还能拍，
                // 只是没有 DNG —— 所以要说清楚，别让人觉得 RAW 开关坏了。
                if (rawReader != null && attempt < 3) {
                    Diagnostics.log("cam", "当前设备不支持 RAW 与 JPEG 同时输出，已切换为 JPEG")
                    runCatching { rawReader?.close() }
                    rawReader = null
                    rawStreamSize = null
                    rawCharId = null
                    onError?.invoke("当前设备不支持 RAW 与 JPEG 同时输出，本次仅保存 JPEG")
                    createSession(surface, previewSize, captureSize, g, attempt + 1)
                    return
                }
                if (boundPhysical != null && attempt == 0) {
                    // 绑定这条路走不通：退回逻辑相机，用变焦比补上倍率
                    boundPhysical = null
                    createSession(surface, previewSize, captureSize, g, attempt + 1)
                    return
                }
                // 高像素档不是每台机器都能和预览流同时开：退到常规档再试一次，
                // 而不是直接告诉用户"相机打不开"。
                val smaller = fallbackCaptureSize(captureSize)
                if (smaller != null && attempt < 2) {
                    Diagnostics.log("cam", "高像素档建不起来，退到 ${smaller.width}x${smaller.height}")
                    createSession(surface, previewSize, smaller, g, attempt + 1)
                } else if (useYuvCapture && attempt < 3) {
                    // YUV 流实在建不起来就退回 JPEG 拍照，至少保证能出片
                    Diagnostics.log("cam", "YUV 拍照流不受支持，退回 JPEG 输出")
                    useYuvCapture = false
                    yuvStreamSupported = false
                    createSession(surface, previewSize, captureSize, g, attempt + 1)
                } else {
                    onError?.invoke("相机会话建立失败，请切换镜头或重启相机后重试")
                }
            }
        }

        runCatching {
            val sc = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, configs, executor, callback)
            // 会话级私有参数（ISZ、sensor mode 这类）只能从这里进，且必须重建会话才生效。
            // 之前这条通道根本没接上 —— 界面上勾了「传感器内变焦」其实什么都没发生。
            sessionParameters(dev)?.let { sp ->
                runCatching { sc.setSessionParameters(sp) }
                    .onFailure { Diagnostics.log("cam", "会话参数下发被拒：${it.javaClass.simpleName}") }
            }
            dev.createCaptureSession(sc)
        }.onFailure {
            Diagnostics.log("cam", "createCaptureSession 抛异常：${it.javaClass.simpleName} ${it.message}")
            if (boundPhysical != null && attempt == 0) {
                boundPhysical = null
                createSession(surface, previewSize, captureSize, g, attempt + 1)
            } else {
                val smaller = fallbackCaptureSize(captureSize)
                if (smaller != null && attempt < 2) {
                    createSession(surface, previewSize, smaller, g, attempt + 1)
                } else {
                    onError?.invoke("相机会话建立失败：${it.javaClass.simpleName}")
                }
            }
        }
    }

    /**
     * 高像素档建不起会话时的退路：同画幅、面积不超过 13MP 的最大一档。
     *
     * 为什么是 13MP：这是绝大多数机器"预览 + 拍照"能同时开的常规上限
     * （4000×3000 上下）。高像素档要单独切 sensor 读出模式，预览流常常得让位。
     */
    private fun fallbackCaptureSize(current: Size): Size? {
        if (current.width.toLong() * current.height <= 14_000_000L) return null
        val l = lens ?: return null
        val want = aspect
        return l.jpegSizes
            .filter { it.width.toLong() * it.height <= 14_000_000L }
            .filter { abs(it.width.toFloat() / it.height - want) / want < 0.03f }
            .maxByOrNull { it.width.toLong() * it.height }
    }

    // ================================================================ 首帧看门狗

    /**
     * 会话建立成功、但一帧都不来 —— 这类故障 configure 阶段完全看不出来。
     *
     * 现场症状就是"打开相机界面没有画面"：权限给了，日志里还写着「会话就绪」，
     * 屏幕上从第一秒到用户退出都是同一块黑玻璃，也没有任何报错。多摄机型上很常见，
     * 成因通常是下面三种之一，而且它们都只在**部分机型**上触发：
     *
     *  1. **高像素档抢走了 sensor 读出模式**。默认"最高"档会选到 200MP 那一级
     *     （`getHighResolutionOutputSizes` 并进来的），HAL 接受这个组合、把 sensor
     *     切到全像素读出，但那条模式根本喂不动预览流；
     *  2. **绑了物理子相机**。`setPhysicalCameraId` 之后 configure 成功、帧不流，
     *     是几家国产多摄 HAL 都出现过的行为；
     *  3. **RAW 多挂一路输出**。某些 HAL 在"预览 + JPEG + RAW"三路时会静默短路。
     *
     * 所以这里不只是超时报错，而是按上面三种成因**从后往前拆**，每拆一档重建一次
     * 会话：不挂 RAW → 不绑子相机 → 退到常规像素档。三档都不行才报错，让用户看到
     * 到底发生了什么，而不是对着一块黑屏猜。
     */
    private fun armWatchdog(g: Int, surface: Surface, previewSize: Size, captureSize: Size) {
        disarmWatchdog()
        val r = Runnable { onWatchdogTimeout(g, surface, previewSize, captureSize) }
        watchdog = r
        handler.postDelayed(r, FIRST_FRAME_TIMEOUT_MS)
    }

    private fun disarmWatchdog() {
        watchdog?.let { handler.removeCallbacks(it) }
        watchdog = null
    }

    private fun onWatchdogTimeout(g: Int, surface: Surface, previewSize: Size, captureSize: Size) {
        watchdog = null
        if (g != gen) return
        if (sawResult && hasRenderedFrames()) { maybeFirstFrame(0); return }
        Diagnostics.log(
            "cam",
            "取景 ${FIRST_FRAME_TIMEOUT_MS} ms 无任何帧：档位=$degradeLevel " +
                "绑定=${boundPhysical ?: "无"} 拍照=${captureSize.width}x${captureSize.height} " +
                "RAW=${rawReader != null} 预览=${previewSize.width}x${previewSize.height}"
        )
        if (degradeLevel >= MAX_DEGRADE) {
            lens?.let { CamProbe.blacklistLens(ctx, it.key) }
            onError?.invoke("相机没有画面输出，这颗镜头已临时禁用；可在镜头页恢复")
            return
        }
        val level = degradeLevel
        degradeLevel++
        gen++
        val ng = gen
        closeSession()
        when (level) {
            0 -> {
                allowRaw = false
                Diagnostics.log("cam", "降级 ①：本次会话不挂 RAW 输出")
                createSession(surface, previewSize, captureSize, ng, 0)
            }
            1 -> {
                allowRaw = false
                if (boundPhysical != null) {
                    boundPhysical = null
                    // 倍率不在这里设：createSession 的"没绑子相机"分支会按
                    // lens.bindable 取 intrinsicZoom，在这里设会被它紧接着覆盖。
                    Diagnostics.log("cam", "降级 ②：不绑物理子相机，改用逻辑相机 + 变焦比补倍率")
                } else {
                    Diagnostics.log("cam", "降级 ②：本来没绑子相机，保持逻辑相机")
                }
                createSession(surface, previewSize, captureSize, ng, 0)
            }
            else -> {
                val smaller = fallbackCaptureSize(captureSize) ?: regularCaptureSize(captureSize)
                Diagnostics.log("cam", "降级 ③：拍照档退到 ${smaller.width}x${smaller.height}")
                lastCaptureSize = smaller
                onCaptureSize?.invoke(smaller)
                createSession(surface, previewSize, smaller, ng, 0)
            }
        }
    }

    /**
     * 与 [fallbackCaptureSize] 的区别：那个只在**高于** 14 MP 时才给退路，
     * 这个方法不管当前多大，都从这颗镜头的 JPEG 尺寸里挑一档"预览与拍照能同时开"
     * 的常规尺寸（≤13 MP）。降级第三档用它，避免"已经不算大"时无档可降。
     */
    private fun regularCaptureSize(current: Size): Size {
        val pool = lens?.jpegSizes.orEmpty().filter { it.width > 0 && it.height > 0 }
        val want = aspect
        val fit = pool.filter { it.width.toLong() * it.height <= 13_000_000L }
        return fit.filter { abs(it.width.toFloat() / it.height - want) / want < 0.03f }
            .maxByOrNull { it.width.toLong() * it.height }
            ?: fit.maxByOrNull { it.width.toLong() * it.height }
            ?: current
    }

    /**
     * 把 RAW_SENSOR 那一帧写成 DNG。
     *
     * 这是**真 RAW**：`DngCreator` 从 `CameraCharacteristics` 取 ColorFilterArrangement、
     * 黑电平、白电平、中性色矩阵，从 `TotalCaptureResult` 取当次曝光的 ISO / 快门 /
     * 增益 / 镜头暗角校正，然后原样把 16 位 Bayer 数据封进 DNG 容器。
     * 换句话说，存下来的是**传感器读出的原始马赛克**，不是"把 JPEG 改个后缀"。
     */
    /**
     * RAW 那一帧到了。
     *
     * Camera2 **不保证** `onImageAvailable` 与 `onCaptureCompleted` 谁先到。这台机器
     * （小米 25019PNF3C）实测 RAW 的图先到、result 晚 ~30ms —— 于是"取最后一个
     * result"永远是 null，每一张都打一行"RAW 缺配对结果，丢弃这一帧"，最后只有 JPG。
     * 这就是"开了 RAW 导出的还是 JPG"的真因。
     *
     * 现在图先到就挂住（[pendingRaw]），等 onCaptureCompleted 拿时间戳配上再写；
     * 配对只认 `image.timestamp == SENSOR_TIMESTAMP`，不拿预览帧的结果凑数。
     */
    private fun drainRaw(r: ImageReader, g: Int) {
        val image = runCatching { r.acquireNextImage() }.getOrNull() ?: return
        val ts = image.timestamp
        if (g != gen) {
            runCatching { image.close() }
            return
        }
        // 只挂一帧：RAW 缓冲只有 1–2 块，多挂会直接把管线堵死
        pendingRaw?.let {
            pendingRaw = null
            runCatching { it.close() }
            Diagnostics.log("cam", "上一帧 RAW 没等到配对，丢弃")
        }
        val res = resultByTs[ts]
        if (res == null) {
            pendingRaw = image
            pendingRawTs = ts
            Diagnostics.log("cam", "RAW 先到，等配对 ts=$ts")
            return
        }
        writeDng(image, res, ts, g)
    }

    /** 把一帧 RAW 写成 DNG。放到单独线程，别拖住拍照管线。 */
    private fun writeDng(image: Image, res: TotalCaptureResult, ts: Long, g: Int) {
        rawWorker.execute {
            try {
                if (g != gen) return@execute
                val ch = runCatching {
                    mgr.getCameraCharacteristics(rawCharId ?: lens?.physicalId ?: openId ?: "0")
                }.getOrNull()
                if (ch == null) {
                    Diagnostics.log("cam", "RAW 拿不到 characteristics，丢弃")
                    return@execute
                }
                val deg = imageRotation()
                val dng = DngCreator(ch, res)
                try {
                    dng.setOrientation(CamExif.exifOrientation(deg))
                    val bos = ByteArrayOutputStream(24 * 1024 * 1024)
                    dng.writeImage(bos, image)
                    val bytes = bos.toByteArray()
                    if (bytes.size > 1024) {
                        Diagnostics.log("cam", "DNG ${image.width}×${image.height} ${bytes.size / 1024}KB")
                        onDng?.invoke(bytes, ts)
                    } else {
                        Diagnostics.log("cam", "DNG 只有 ${bytes.size} 字节，丢弃")
                    }
                } finally {
                    runCatching { dng.close() }
                }
            } catch (t: Throwable) {
                Diagnostics.log("cam", "DNG 写入失败：${t.javaClass.simpleName} ${t.message}")
                onError?.invoke("RAW 写入失败，本次仅保存 JPEG")
            } finally {
                runCatching { image.close() }
            }
        }
    }

    /**
     * r82.1：照搬 PhotonCamera 1.17.1.1 的 YUV 出图。
     * native 一次产出：8-bit 照片（走原 onJpeg 链路）+ 16-bit JXL 原始底片（onRaw16）。
     * 任何一步失败都记日志并尽量用 8-bit bitmap 兜底，绝不丢片。
     */
    private fun drainYuv(r: ImageReader, g: Int) {
        val image = runCatching { r.acquireNextImage() }.getOrNull() ?: return
        try {
            if (g != gen) return
            val deg = imageRotation()
            val stamp = image.timestamp.takeIf { it != 0L } ?: shotStamp
            val ar = aspectToPhoton(aspect)
            val safe = com.hinnka.mycamera.model.SafeImage(image)
            // native 目标尺寸：按画幅裁切后的尺寸（照搬上游 BitmapUtils.calculateProcessedRect）
            val rect = com.hinnka.mycamera.utils.BitmapUtils.calculateProcessedRect(
                image.width, image.height, ar, null, deg
            )
            val tw = rect.width().coerceAtLeast(2)
            val th = rect.height().coerceAtLeast(2)
            val preview = try {
                android.graphics.Bitmap.createBitmap(tw, th, android.graphics.Bitmap.Config.ARGB_8888)
            } catch (e: OutOfMemoryError) {
                Diagnostics.log("cam", "YUV 出图 OOM，退回 JPEG reader")
                useYuvCapture = false
                yuvStreamSupported = false
                null
            }
            if (preview == null) return

            val jxlPath = java.io.File(raw16Dir, "f_$stamp.jxl").absolutePath
            val ok = try {
                com.hinnka.mycamera.utils.YuvProcessor.processAndSave16(
                    safe, ar, deg, jxlPath, null, preview
                )
            } catch (t: Throwable) {
                Diagnostics.log("cam", "native YUV 出图失败：${t.javaClass.simpleName} ${t.message}")
                false
            }
            Diagnostics.log("cam", "YUV 出图 ok=$ok ${tw}x${th} 方向=${deg}°")

            // HAL 首帧偶发全黑 YUV（会话刚建好、AE 未收敛）：整幅采样最大值 ≤6
            // 说明不是真实暗光而是无效帧，丢弃这一帧并补拍一次，绝不存黑片。
            var lumMax = 0
            var lumSum = 0L
            var lumN = 0
            val sx = maxOf(1, tw / 32)
            val sy = maxOf(1, th / 32)
            for (py in 0 until th step sy) {
                for (px in 0 until tw step sx) {
                    val argb = preview.getPixel(px, py)
                    val lum = maxOf(argb shr 16 and 0xff, argb shr 8 and 0xff, argb and 0xff)
                    if (lum > lumMax) lumMax = lum
                    lumSum += lum
                    lumN++
                }
            }
            if (lumN > 0 && lumMax <= 6) {
                Diagnostics.log("cam", "YUV 全黑帧 max=$lumMax 均值=${lumSum / lumN} $tw×$th，丢弃并补拍一次")
                runCatching { java.io.File(jxlPath).delete() }
                if (yuvBlackRetry < 1) {
                    yuvBlackRetry++
                    handler.postDelayed({ takePicture() }, 350)
                }
                return
            }
            yuvBlackRetry = 0

            if (ok) {
                // 16-bit 原始底片路径交给上层（供胶片柜导入引擎一）
                runCatching { onRaw16?.invoke(jxlPath, stamp) }
            }
            // 8-bit 照片压成 JPEG 走原链路 —— 无论 native 是否成功都尽量出片
            val bytes = ByteArrayOutputStream().use { bos ->
                if (!preview.compress(android.graphics.Bitmap.CompressFormat.JPEG, jpegQuality, bos)) null
                else bos.toByteArray()
            }
            preview.recycle()
            if (bytes != null) {
                onJpeg?.invoke(bytes, 0, stamp) // 像素已由 native 转正，不再二次旋转
            } else {
                Diagnostics.log("cam", "YUV 出图 JPEG 编码失败")
            }
        } catch (t: Throwable) {
            Diagnostics.log("cam", "drainYuv 失败：${t.javaClass.simpleName} ${t.message}")
        } finally {
            runCatching { image.close() }
        }
    }

    /** Deyva 的画幅 float → Photon 的 AspectRatio enum（照搬的上游 native 需要）。 */
    private fun aspectToPhoton(a: Float): com.hinnka.mycamera.camera.AspectRatio {
        val order = listOf(
            4f / 3f to com.hinnka.mycamera.camera.AspectRatio.RATIO_4_3,
            1f to com.hinnka.mycamera.camera.AspectRatio.RATIO_1_1,
            16f / 9f to com.hinnka.mycamera.camera.AspectRatio.RATIO_16_9,
            65f / 24f to com.hinnka.mycamera.camera.AspectRatio.XPAN,
            21f / 9f to com.hinnka.mycamera.camera.AspectRatio.RATIO_21_9,
        )
        return order.minByOrNull { kotlin.math.abs(it.first - a) }?.second
            ?: com.hinnka.mycamera.camera.AspectRatio.RATIO_4_3
    }

    private fun drainJpeg(r: ImageReader, g: Int) {
        val image = runCatching { r.acquireNextImage() }.getOrNull() ?: return
        try {
            if (g != gen) return
            val buf = image.planes[0].buffer
            val bytes = ByteArray(buf.remaining())
            buf.get(bytes)
            val deg = imageRotation()
            Diagnostics.log("cam", "出片 方向=${deg}° 传感器=${lens?.sensorOrientation} " +
                "屏幕=${displayRotation} 前摄=${facing == CameraCharacteristics.LENS_FACING_FRONT} " +
                "校正=$photoRotationOffset")
            val stamp = image.timestamp.takeIf { it != 0L } ?: shotStamp
            onJpeg?.invoke(bytes, deg, stamp)
        } catch (t: Throwable) {
            Diagnostics.log("cam", "取 JPEG 失败：${t.javaClass.simpleName}")
        } finally {
            runCatching { image.close() }
        }
    }

    // ================================================================ 请求

    private fun buildCaps(previewSize: Size): CamCaps {
        val l = lens ?: error("no lens")
        val ch = runCatching { mgr.getCameraCharacteristics(l.physicalId ?: l.openId) }.getOrNull()
            ?: runCatching { mgr.getCameraCharacteristics(l.openId) }.getOrNull()
        val evRange = ch?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val evStep = ch?.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
        val awb = ch?.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.toList() ?: emptyList()
        val zoomRange = ch?.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        val capsList = ch?.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        val ois = ch?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            ?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
        val vStab = ch?.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            ?.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true
        val fps = runCatching {
            ch?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?.map { it.lower..it.upper }?.distinct().orEmpty()
        }.getOrDefault(emptyList())
        availableAfModes = ch?.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
        availableAeModes = ch?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: intArrayOf()
        availableEdgeModes = ch?.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: intArrayOf()
        availableNoiseReductionModes =
            ch?.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: intArrayOf()
        availableAberrationModes =
            ch?.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES) ?: intArrayOf()
        availableShadingModes = ch?.get(CameraCharacteristics.SHADING_AVAILABLE_MODES) ?: intArrayOf()
        availableHotPixelModes =
            ch?.get(CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES) ?: intArrayOf()
        availableDistortionModes =
            ch?.get(CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES) ?: intArrayOf()
        availableVideoStabModes =
            ch?.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: intArrayOf()
        maxAfRegions = ch?.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
        maxAeRegions = ch?.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
        focusDistanceKeyAvailable = runCatching {
            ch?.availableCaptureRequestKeys?.contains(CaptureRequest.LENS_FOCUS_DISTANCE) == true
        }.getOrDefault(false)
        return CamCaps(
            lens = l,
            previewSize = previewSize,
            captureSizes = l.jpegSizes,
            evRange = evRange?.let { it.lower..it.upper } ?: (0..0),
            evStep = if (evStep > 0f) evStep else 1f / 3f,
            isoRange = l.isoRange,
            shutterRange = l.shutterRange,
            minFocusDiopter = l.minFocusDiopter,
            maxZoom = zoomRange?.upper ?: l.maxZoom,
            manualSensor = l.manualSensor,
            manualFocus = l.manualFocus,
            supportsRaw = capsList.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW),
            awbModes = awb,
            sensorOrientation = l.sensorOrientation,
            activeArray = ch?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE),
            ois = ois,
            videoStab = vStab,
            fpsRanges = fps,
        )
    }

    /**
     * 下发重复请求（预览）。
     *
     * r171.9.63：不再每次从 TEMPLATE_MANUAL 重建 builder：连续拖动时旧请求被判过期、
     * 新请求又因某些 HAL 不接受模板而失败，用户看到的就是黑屏。现在 builder 在会话
     * 建好时创建一次、surface 只 addTarget 一次；这里只按当前参数 mutate 后下发。
     */
    /** 33 ms 内只下发一次：捏合变焦一帧一个事件，逐个 setRepeatingRequest 会掉帧。 */
    private fun scheduleApply() {
        if (applyScheduled) return
        applyScheduled = true
        handler.postDelayed({ applyScheduled = false; applyRepeating() }, 33)
    }

    private fun applyRepeating() {
        val s = session ?: return
        val l = lens ?: return
        val b = previewRequestBuilder ?: return
        fill(b, l, forCapture = false)
        runCatching {
            s.setRepeatingRequest(b.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    sess: CameraCaptureSession,
                    req: CaptureRequest,
                    result: TotalCaptureResult,
                ) = onResult(result)

                override fun onCaptureProgressed(
                    sess: CameraCaptureSession,
                    req: CaptureRequest,
                    partial: CaptureResult,
                ) = onResult(partial)
            }, handler)
        }.onFailure {
            Diagnostics.log("cam", "预览请求失败：${it.javaClass.simpleName}")
            onError?.invoke("预览参数被相机拒绝，已保留上一帧")
        }
    }

    private fun detectSceneChange(iso: Int, exposure: Long, distance: Float) {
        if (!aeAfLocked) {
            focusRefIso = 0
            focusRefExposure = 0L
            focusRefDistance = 0f
            focusSettleFrames = 0
            sceneChangeFrames = 0
            return
        }
        if (focusRefIso <= 0 || focusRefExposure <= 0L) {
            focusRefIso = iso
            focusRefExposure = exposure
            focusRefDistance = distance
            focusSettleFrames = 5
            sceneChangeFrames = 0
            return
        }
        if (focusSettleFrames > 0) { focusSettleFrames--; return }
        if (iso <= 0 || exposure <= 0L) return
        val ref = focusRefIso.toDouble() * focusRefExposure.toDouble()
        val cur = iso.toDouble() * exposure.toDouble()
        val exposureJump = ref > 0 && cur > 0 &&
            (if (cur >= ref) cur / ref else ref / cur) > 1.55
        val focusJump = focusRefDistance > 0f && distance > 0f &&
            abs(distance - focusRefDistance) > 0.2f
        if (exposureJump || focusJump) {
            sceneChangeFrames++
            if (sceneChangeFrames >= 3) {
                aeAfLocked = false
                afRegion = null
                aeRegion = null
                afTriggerPending = false
                onLockLost?.invoke()
                Diagnostics.log("cam", "场景变化：已解除 AE/AF 锁定并恢复连续对焦")
                applyRepeating()
                focusRefIso = 0
                sceneChangeFrames = 0
            }
        } else sceneChangeFrames = 0
    }

    private fun maybeFirstFrame(retries: Int) {
        if (!awaitingFirstFrame) return
        if (hasRenderedFrames()) {
            awaitingFirstFrame = false
            disarmWatchdog()
            Diagnostics.log("cam", "取景首帧 ${System.currentTimeMillis() - firstFrameAt} ms")
            if (degradeLevel > 0) {
                val notes = mutableListOf<String>()
                if (rawEnabled && !allowRaw) notes += "本次未启用 RAW"
                if (lens?.bindable == true && boundPhysical == null) notes += "裁切放大"
                if (degradeLevel >= MAX_DEGRADE) notes += "常规像素档"
                onError?.invoke("取景已恢复" + if (notes.isEmpty()) "" else "（${notes.joinToString("、")}）")
            }
            onFirstFrame?.invoke()
        } else if (retries < 12) {
            handler.postDelayed({ maybeFirstFrame(retries + 1) }, 150)
        }
    }

    private fun onResult(result: CaptureResult) {
        if (!sawResult) {
            sawResult = true
            Diagnostics.log("cam", "相机元数据首帧 ${System.currentTimeMillis() - firstFrameAt} ms")
        }
        if (awaitingFirstFrame) {
            val state = result.get(CaptureResult.CONTROL_AWB_STATE)
            val converged = state == null || state == CaptureResult.CONTROL_AWB_STATE_CONVERGED
            val timeout = System.currentTimeMillis() - firstFrameAt > 900
            if (converged || timeout || awbMode != CaptureRequest.CONTROL_AWB_MODE_AUTO) {
                maybeFirstFrame(0)
            }
        }
        val isoV = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0
        val shutter = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L
        val fd = result.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: 0f
        val awb = result.get(CaptureResult.CONTROL_AWB_STATE) ?: 0
        // 这两项是"自动闪该不该亮"的判据：AE_STATE = FLASH_REQUIRED 是 HAL 自己的
        // 测光结论，比自己拿 ISO/快门去猜靠谱得多。
        lastAeState = result.get(CaptureResult.CONTROL_AE_STATE) ?: -1
        if (isoV > 0) lastIso = isoV
        if (shutter > 0) lastShutter = shutter
        val now = System.currentTimeMillis()
        if (isoV > 0 && now - lastReadingAt > 250) {
            lastReadingAt = now
            onReading?.invoke(Reading(isoV, shutter, fd, awb))
        }
        detectSceneChange(isoV, shutter, fd)
    }

    /** 把当前所有设置写进 builder。预览与拍照共用，区别只在 flash/AF/画质。 */
    private fun fill(b: CaptureRequest.Builder, l: Lens, forCapture: Boolean) {
        val c = caps

        // ---- 曝光 ----
        val ev = (c?.evRange)?.let { clampEv(it, evSteps) }
        if (ev != null) runCatching { b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, ev) }

        // 要不要靠**闪光灯本身**打这一枪。
        // 手电补光（lightViaTorch）期间灯已经亮着，拍照请求里就该写 OFF，
        // 否则 HAL 会在手电还亮着的时候再闪一次，很多机器直接报错不拍。
        val wantFlash = forCapture && flashCapable && flashMode != CamFlash.OFF && !lightViaTorch

        when {
            // 闪光优先于手动曝光：AE_MODE_OFF 时 HAL 不会点灯（曝光已经定死、
            // 没有预闪的必要），"强制闪光不亮"有一半是死在这条分支上。
            wantFlash -> {
                runCatching {
                    b.set(
                        CaptureRequest.CONTROL_AE_MODE,
                        if (flashMode == CamFlash.AUTO) CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
                        else CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                    )
                }
                // AE 锁着的时候闪光不会触发：曝光已经定死，HAL 没有理由去预闪。
                runCatching { b.set(CaptureRequest.CONTROL_AE_LOCK, false) }
            }
            // 手电补光期间即使开着"手动曝光"也要交回 AE：灯亮起来以后真实亮度变了，
            // 拿开灯前的固定 ISO/快门去拍，等于白点一盏灯。拍完灯灭，下一帧自动回到手动。
            manualExposure && l.manualSensor && !lightViaTorch &&
                availableAeModes.contains(CaptureRequest.CONTROL_AE_MODE_OFF) -> {
                runCatching { b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF) }
                runCatching { b.set(CaptureRequest.SENSOR_SENSITIVITY, iso.coerceIn(l.isoRange.first, l.isoRange.last)) }
                val wanted = shutterNs.coerceIn(l.shutterRange.first, l.shutterRange.last)
                val previewShutter = if (forCapture) wanted else wanted.coerceAtMost(MAX_PREVIEW_EXPOSURE_TIME)
                runCatching { b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, previewShutter) }
                runCatching { b.set(CaptureRequest.CONTROL_AE_LOCK, false) }
            }
            else -> {
                runCatching { b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON) }
                // 手电刚打开时画面会突然变亮，AE 必须能重新收敛；这时候锁曝光等于
                // 拿开灯前的测光值去拍一张被照亮的照片，必然过曝。
                runCatching { b.set(CaptureRequest.CONTROL_AE_LOCK, aeAfLocked && !lightViaTorch) }
            }
        }

        // ---- 白平衡 ----
        // 手动色温（照搬 PhotonCamera）：设备支持 AWB_OFF 时用 Tanner Helland 的 RGGB
        // 增益下发；set 失败（HAL 不支持 GAINS）就退回最接近的 AWB 预设，绝不留 AWB_OFF
        // 又不给增益 —— 那正是"整片发绿"的成因。
        val manualWb = awbKelvin > 0 && c != null &&
            c.awbModes.contains(CaptureRequest.CONTROL_AWB_MODE_OFF)
        var gainsApplied = false
        if (manualWb) {
            val gains = PhotonAlgorithms.kelvinToRggb(awbKelvin)
            val ok = runCatching {
                b.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
                b.set(
                    CaptureRequest.COLOR_CORRECTION_MODE,
                    CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
                )
                b.set(
                    CaptureRequest.COLOR_CORRECTION_GAINS,
                    android.hardware.camera2.params.RggbChannelVector(
                        gains[0], gains[1], gains[2], gains[3]
                    )
                )
            }.isSuccess
            gainsApplied = ok
        }
        // 这一行必须每次都在。缺了它，用过 PRO 之后再开会话就是 AWB_OFF（整片发绿）。
        val mode = when {
            gainsApplied -> CaptureRequest.CONTROL_AWB_MODE_OFF
            awbKelvin > 0 -> PhotonAlgorithms.kelvinToPresetAwb(awbKelvin)
            awbMode == CaptureRequest.CONTROL_AWB_MODE_AUTO ||
                c == null || c.awbModes.isEmpty() || awbMode in c.awbModes -> awbMode
            else -> CaptureRequest.CONTROL_AWB_MODE_AUTO
        }.let { m -> if (c != null && c.awbModes.isNotEmpty() && m !in c.awbModes &&
            m != CaptureRequest.CONTROL_AWB_MODE_OFF) CaptureRequest.CONTROL_AWB_MODE_AUTO else m }
        runCatching { b.set(CaptureRequest.CONTROL_AWB_MODE, mode) }
        runCatching { b.set(CaptureRequest.CONTROL_AWB_LOCK, false) }
        // 手动 WB 已经设了 TRANSFORM_MATRIX + GAINS，这里不能再覆盖成 FAST/HQ。
        if (!gainsApplied) runCatching {
            b.set(
                CaptureRequest.COLOR_CORRECTION_MODE,
                if (forCapture) CaptureRequest.COLOR_CORRECTION_MODE_HIGH_QUALITY
                else CaptureRequest.COLOR_CORRECTION_MODE_FAST
            )
        }
        // ---- 对焦 ----
        // 照搬上游：显式复位 CONTROL_MODE=AUTO 与 AF_TRIGGER=IDLE。
        // 有些 HAL 在单次 AF 触发后一直留着旧 trigger，预览请求就此停在不稳定状态。
        runCatching { b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO) }
        if (manualFocus && l.manualFocus && focusDistanceKeyAvailable) {
            runCatching {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, diopter.coerceIn(0f, l.minFocusDiopter))
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            }
        } else {
            val region = afRegion
            val afMode = if (region != null && CaptureRequest.CONTROL_AF_MODE_AUTO in availableAfModes)
                CaptureRequest.CONTROL_AF_MODE_AUTO else resolveAfMode()
            runCatching { b.set(CaptureRequest.CONTROL_AF_MODE, afMode) }
            if (maxAfRegions > 0) {
                runCatching {
                    b.set(CaptureRequest.CONTROL_AF_REGIONS, if (region != null) arrayOf(region) else null)
                }
            }
            // 点按的那块优先（2 秒），之后回到测光模式给的那块
            if (maxAeRegions > 0) {
                val ae = aeRegion ?: meterRegion()
                runCatching {
                    b.set(CaptureRequest.CONTROL_AE_REGIONS, if (ae != null) arrayOf(ae) else null)
                }
            }
            val trigger = if (!forCapture && afTriggerPending) {
                afTriggerPending = false
                CaptureRequest.CONTROL_AF_TRIGGER_START
            } else CaptureRequest.CONTROL_AF_TRIGGER_IDLE
            runCatching { b.set(CaptureRequest.CONTROL_AF_TRIGGER, trigger) }
        }

        // ---- 变焦 ----
        val want = zoom * fallbackFactor.coerceAtLeast(1f)
        val z = want.coerceIn(l.minZoom.coerceAtMost(1f), max(l.maxZoom, 1f))
        val hasZoomRatio = runCatching {
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, z)
            true
        }.getOrDefault(false)
        if (!hasZoomRatio) {
            val rect = c?.activeArray
            if (rect != null && z > 1.001f) {
                val w = (rect.width() / z).toInt().coerceAtLeast(16)
                val h = (rect.height() / z).toInt().coerceAtLeast(16)
                val cx = rect.centerX()
                val cy = rect.centerY()
                runCatching {
                    b.set(
                        CaptureRequest.SCALER_CROP_REGION,
                        Rect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
                    )
                }
            }
        }

        // ---- 闪光 ----
        //
        // 预览请求：手电打开时写 TORCH；拍照请求：手电补光时写 OFF（灯已经亮着），
        // 走 SINGLE 的时候写 SINGLE。
        val flashModeNow = when {
            forCapture && wantFlash -> CaptureRequest.FLASH_MODE_SINGLE
            !forCapture && torchOn -> CaptureRequest.FLASH_MODE_TORCH
            else -> CaptureRequest.FLASH_MODE_OFF
        }
        runCatching { b.set(CaptureRequest.FLASH_MODE, flashModeNow) }

        // ---- 成像意图 / 画质档位 / 防抖 ----
        //
        // 这一块以前只在 engineFit 打开时给"轻锐化 + 轻降噪"，等于**拍照**那一路
        // 走的是 FAST 管线：HAL 为了帧率把多帧对齐和高频恢复都省了。用户看到的
        // 就是"糊、脏、像没对上焦"—— 而尺寸其实一直是这颗 sensor 能出的满档。
        //
        // 静帧没有帧率压力，所以拍照一律拉到 HIGH_QUALITY：
        //   · NOISE_REDUCTION HIGH：多帧对齐 + 时域降噪，暗部不糊成一块；
        //   · EDGE HIGH：细节恢复走完整算法（FAST 那套卷积会把细纹理抹平）；
        //   · COLOR_CORRECTION_ABERRATION HIGH：紫边在源头修掉；
        //   · SHADING HIGH：暗角在传感器域校正完，引擎才不会把镜头暗角当"曝光不均"放大。
        // 预览保持 FAST：取景要跟手，这一档差的是细节，不是构图。
        runCatching {
            b.set(
                CaptureRequest.CONTROL_CAPTURE_INTENT,
                if (forCapture) CaptureRequest.CONTROL_CAPTURE_INTENT_STILL_CAPTURE
                else CaptureRequest.CONTROL_CAPTURE_INTENT_PREVIEW,
            )
        }
        // 画质档位一律按 *_AVAILABLE_*_MODES 逐级降级（照搬上游 applyImageQualitySettings
        // 与 applyStillPostProcessingSettings）。硬写 HIGH_QUALITY 在部分机型上会被 HAL
        // 直接拒掉整个请求，表现就是"打开黑屏"或"按快门没反应"。
        val wantEdge = if (forCapture) CaptureRequest.EDGE_MODE_HIGH_QUALITY else CaptureRequest.EDGE_MODE_FAST
        selectBestMode(availableEdgeModes, wantEdge, CaptureRequest.EDGE_MODE_FAST)?.let { m ->
            runCatching { b.set(CaptureRequest.EDGE_MODE, m) }
        }
        val wantNr = if (forCapture) CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
        else CaptureRequest.NOISE_REDUCTION_MODE_FAST
        selectBestMode(availableNoiseReductionModes, wantNr, CaptureRequest.NOISE_REDUCTION_MODE_FAST)?.let { m ->
            runCatching { b.set(CaptureRequest.NOISE_REDUCTION_MODE, m) }
        }
        val hi = forCapture
        selectBestMode(
            availableAberrationModes,
            if (hi) CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY else CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_FAST,
            CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_FAST,
            CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_OFF,
        )?.let { m -> runCatching { b.set(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, m) } }
        selectBestMode(
            availableHotPixelModes,
            if (hi) CaptureRequest.HOT_PIXEL_MODE_HIGH_QUALITY else CaptureRequest.HOT_PIXEL_MODE_FAST,
            CaptureRequest.HOT_PIXEL_MODE_FAST,
            CaptureRequest.HOT_PIXEL_MODE_OFF,
        )?.let { m -> runCatching { b.set(CaptureRequest.HOT_PIXEL_MODE, m) } }
        selectBestMode(
            availableShadingModes,
            if (hi) CaptureRequest.SHADING_MODE_HIGH_QUALITY else CaptureRequest.SHADING_MODE_FAST,
            CaptureRequest.SHADING_MODE_FAST,
            CaptureRequest.SHADING_MODE_OFF,
        )?.let { m -> runCatching { b.set(CaptureRequest.SHADING_MODE, m) } }
        selectBestMode(
            availableDistortionModes,
            if (hi) CaptureRequest.DISTORTION_CORRECTION_MODE_HIGH_QUALITY else CaptureRequest.DISTORTION_CORRECTION_MODE_FAST,
            CaptureRequest.DISTORTION_CORRECTION_MODE_FAST,
            CaptureRequest.DISTORTION_CORRECTION_MODE_OFF,
        )?.let { m -> runCatching { b.set(CaptureRequest.DISTORTION_CORRECTION_MODE, m) } }
        // 光学防抖：**预览也开着**。
        //
        // 以前预览写 OFF，理由是"某些 HAL 在 OIS 与电子防抖之间来回切，画面会游"。
        // 但代价是长焦的取景器一直在抖 —— 而长焦把每一度抖都放大四倍，用户看到的
        // 就是"果冻"。专业相机、手机原厂相机在取景时都是常开 OIS 的，这里跟它们一致。
        if (c?.ois == true) {
            runCatching {
                b.set(
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON,
                )
            }
        }
        // 电子防抖显式关掉：它会裁切并逐帧变形，长焦下那种"画面游动/被拉扯"多半是它。
        // 只在设备声明支持该 key 时下发，免得老机器拒掉整个请求。
        selectBestMode(
            availableVideoStabModes,
            CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
        )?.let { m -> runCatching { b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, m) } }
        // 长焦防果冻：请求一个更高的目标帧率，逼 HAL 换到读出更快的 sensor 模式。
        // 只对预览、只对长焦生效 —— 主摄本来就是最快的那一档，超广角也不需要。
        if (!forCapture && teleSmooth && l.intrinsicZoom > 1.4f) {
            val fast = c?.fpsRanges.orEmpty()
                .filter { it.first >= 24 && it.last >= 50 }
                .maxByOrNull { it.last }
            if (fast != null) {
                runCatching {
                    b.set(
                        CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                        Range(fast.first, fast.last),
                    )
                }
            }
        }

        // ---- 底片中立（为冲洗引擎）----
        //
        // 相机厂那套"讨喜"的成像在这里要收起来：场景识别、美颜、特效一律禁用。
        // 锐化/降噪的**档位**不在这条开关的管辖范围内 —— 那两项控制的是"算得多细"，
        // 不是"加多少锐"。要真正中性，靠的是 engineFit 关掉场景/特效 + 引擎自己
        // 按胶片曲线重算，而不是让 HAL 用 FAST 草草了事。
        if (forCapture && engineFit) {
            runCatching { b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO) }
            runCatching { b.set(CaptureRequest.CONTROL_SCENE_MODE, CaptureRequest.CONTROL_SCENE_MODE_DISABLED) }
            runCatching { b.set(CaptureRequest.CONTROL_EFFECT_MODE, CaptureRequest.CONTROL_EFFECT_MODE_OFF) }
        }

        // ---- 厂商私有开关 ----
        if (tweaks.isNotEmpty()) runCatching { CamVendor.apply(b, tweaks, enabledTweaks) }

        if (forCapture) {
            runCatching { b.set(CaptureRequest.JPEG_ORIENTATION, imageRotation()) }
            // 质量可调到 100：默认 96 在细节多的场景（树叶、织物）能看出块状
            runCatching { b.set(CaptureRequest.JPEG_QUALITY, jpegQuality.coerceIn(70, 100).toByte()) }
            runCatching { b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE) }
        }
    }

    private fun clampEv(range: IntRange, steps: Int): Int = steps.coerceIn(range.first, range.last)

    /**
     * 按下快门 —— 带闪光的那一支。
     *
     * ## 为什么改成"手电 + 一枪"而不是 `FLASH_MODE_SINGLE`
     *
     * `FLASH_MODE_SINGLE` 这条路要求太苛刻：必须先发 `AE_PRECAPTURE_TRIGGER` 预闪测光，
     * 再等 `AE_STATE` 走到 PRECAPTURE/CONVERGED，最后把 `AE_MODE_ON_ALWAYS_FLASH` +
     * `FLASH_MODE_SINGLE` 一起写进 STILL_CAPTURE。任何一步被 HAL 忽略（真机上海了去了：
     * 有的不报 AE_STATE、有的在有物理子相机绑定时直接丢弃闪光键、有的在 AE_LOCK 下不点灯），
     * 结果就是"按了强制闪光，灯不亮，照片还是暗的"。
     *
     * 手电（`FLASH_MODE_TORCH`）是另一条完全不同的控制路径：它只要求"把灯打开"，
     * 不参与测光决策，几乎所有 HAL 都实现得干净。于是强制闪 = 先把灯打开 320 ms
     * （AE 在这段时间里按实际亮度重新收敛）→ 拍 → 再关灯。用户看到的是一盏真的
     * 亮起来的灯、一张真的被照亮的照片，而不是"界面写着强制闪光而已"。
     *
     * 自动闪走同一个通道，但只在 AE 明确说 `FLASH_REQUIRED`（测光认为需要补光）时才亮。
     */
    private fun doCapture() {
        val s = session ?: return
        val dev = device ?: return
        val l = lens ?: return

        // 这一枪的拍号：JPEG 与 DNG 都用它命名，落盘时才能配成同一帧底片。
        shotStamp = System.currentTimeMillis()
        lastStillResult = null

        val needLight = flashCapable && when (flashMode) {
            CamFlash.ON -> true
            // 优先信 HAL 的测光结论（FLASH_REQUIRED）；它不报的时候用 ISO/快门的
            // 组合兜底 —— 1600 以上、1/30 s 以上已经是"拍下来会糊或全是噪点"的场合，
            // 补一盏灯只会更好。
            CamFlash.AUTO -> lastAeState == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED ||
                (lastIso >= 1600 && lastShutter >= 33_333_333L)
            else -> false
        }
        if (!needLight) {
            fireStill(dev, s, l)
            return
        }

        // 灯先亮，等 AE 在真实亮度下收敛，再拍
        torchOn = true
        lightViaTorch = true
        applyRepeating()
        Diagnostics.log(
            "cam", "闪光=手电 模式=${if (flashMode == CamFlash.ON) "强制" else "自动"} " +
                "AE=${lastAeState} ISO=${lastIso} 快门=${lastShutter}"
        )

        handler.postDelayed({
            if (session == null) { torchOn = false; lightViaTorch = false; return@postDelayed }
            fireStill(dev, s, l)
            // 拍完再亮一小会儿：JPEG 出图的曝光发生在 shutter 之后，立刻关灯会让
            // 某些机型在最后几行扫描上留下一道暗边。
            handler.postDelayed({
                torchOn = false
                lightViaTorch = false
                applyRepeating()
            }, 550)
        }, 320)
    }

    /** 真正的那一枪。 */
    private fun fireStill(dev: CameraDevice, s: CameraCaptureSession, l: Lens) {
        val b = runCatching {
            dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
        }.getOrNull() ?: return
        reader?.surface?.let { b.addTarget(it) }
        // RAW 与 JPEG 是**同一次曝光**的两份产物：同一个 request 里加两个 target，
        // HAL 一次读出、两路写出。分成两次拍会得到两张不同的底片，那就不是 RAW 了。
        rawReader?.surface?.let { b.addTarget(it) }
        fill(b, l, forCapture = true)
        // 出片条件写一行：尺寸 / 防抖 / 画质档位。用户再问"为什么画质差"，这行就是依据。
        Diagnostics.log(
            "cam",
            "出片请求 ${lastCaptureSize?.let { "${it.width}×${it.height}" } ?: "—"} " +
                "NR=HQ EDGE=HQ ABERR=HQ OIS=${if (caps?.ois == true) "开" else "无"} " +
                "EIS=关 JPG=${jpegQuality} 引擎中立=$engineFit 镜头=${lens?.summary}",
        )
        val req = runCatching { b.build() }.getOrNull()
        if (req == null) {
            onError?.invoke("拍照请求构造失败")
            return
        }
        runCatching {
            s.capture(req, object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureFailed(
                    sess: CameraCaptureSession,
                    request: CaptureRequest,
                    f: CaptureFailure,
                ) {
                    Diagnostics.log("cam", "拍照失败：${f.reason}")
                    onError?.invoke("拍照失败，请重试")
                }

                override fun onCaptureCompleted(
                    sess: CameraCaptureSession,
                    request: CaptureRequest,
                    r: TotalCaptureResult,
                ) {
                    // DNG 要走 DngCreator(characteristics, result)，这两个必须成对；
                    // 这里是唯一拿得到本次曝光完整结果的地方。
                    //
                    // 但**不能**只留"最后一个 result"：预览的 repeating request 一直在跑，
                    // 静态那一枪的结果很快会被下一帧预览覆盖，drainRaw 拿到的就可能是
                    // 一帧 1/60 秒、ISO 200 的预览参数 —— DngCreator 写出来的黑电平/增益
                    // 全错。按 SENSOR_TIMESTAMP 存最近几帧，RAW 用 image.timestamp 去取，
                    // 才是同一枪。
                    lastStillResult = r
                    runCatching {
                        r.get(CaptureResult.SENSOR_TIMESTAMP)?.let { ts ->
                            resultByTs[ts] = r
                            while (resultByTs.size > 6) {
                                val first = resultByTs.keys.first()
                                resultByTs.remove(first)
                            }
                            // RAW 已经挂在那儿了：现在配上，立刻写
                            val pend = pendingRaw
                            if (pend != null && pend.timestamp == ts) {
                                pendingRaw = null
                                Diagnostics.log("cam", "RAW 配对成功 ts=$ts")
                                writeDng(pend, r, ts, gen)
                            }
                        }
                    }
                    Diagnostics.log(
                        "cam", "拍照完成 ISO=${r.get(CaptureResult.SENSOR_SENSITIVITY)} " +
                            "快门=${r.get(CaptureResult.SENSOR_EXPOSURE_TIME)} " +
                            "闪光=${r.get(CaptureResult.FLASH_STATE)}"
                    )
                }
            }, handler)
        }.onFailure { onError?.invoke("拍照请求失败：${it.javaClass.simpleName}") }
    }

    // ================================================================ 尺寸

    private fun supportedSizes(l: Lens): Pair<List<Size>, List<Size>> {
        var preview = l.previewSizes
        var capture = l.jpegSizes
        if (l.physicalId != null) {
            val map = runCatching {
                mgr.getCameraCharacteristics(l.openId)
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            }.getOrNull()
            if (map != null) {
                val lp = runCatching {
                    map.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
                }.getOrDefault(emptyList())
                // 这里也必须走 CamProbe.jpegSizesOf：只拿 getOutputSizes 会把高像素档
                // 过滤掉，等于刚打开的高分辨率又被这一步关回去了。
                val lj = CamProbe.jpegSizesOf(map)
                if (lp.isNotEmpty()) preview = preview.filter { p -> lp.any { it == p } }.ifEmpty { lp }
                if (lj.isNotEmpty()) capture = capture.filter { p -> lj.any { it == p } }.ifEmpty { lj }
            }
        }
        return preview to capture
    }

    private fun pickPreview(sizesIn: List<Size>): Size {
        val sizes = sizesIn.filter { it.width > 0 && it.height > 0 }
        if (sizes.isEmpty()) return Size(1440, 1080)
        val want = aspect
        val matching = sizes.filter { abs(it.width.toFloat() / it.height - want) / want < 0.03f }
        val pool = if (matching.isNotEmpty()) matching else sizes.sortedBy {
            abs(it.width.toFloat() / it.height - want)
        }.take(1)
        // 取景器不需要 4K 的流：1080p 级别的码率足够锐，还能省一半带宽与功耗
        return pool.filter { it.width <= 1920 }.maxByOrNull { it.width.toLong() * it.height }
            ?: pool.minByOrNull { it.width.toLong() * it.height }!!
    }

    private fun pickCapture(sizesIn: List<Size>): Size {
        val sizes = sizesIn.filter { it.width > 0 && it.height > 0 }
        if (sizes.isEmpty()) return Size(4000, 3000)
        val want = aspect
        // 画幅定了就只在这个比例里挑；高像素档几乎都是 4:3，1:1 时不该被它挤掉。
        val matching = sizes.filter { abs(it.width.toFloat() / it.height - want) / want < 0.03f }
        val pool = if (matching.isNotEmpty()) matching else sizes
        // 档位标签是**取整**后的整数 MP：4096×3072 = 12.58MP 会被显示成 "12MP"。
        // 上一版直接拿 12×1e6 当硬上限，于是这一档被自己的标签排除掉，
        // 一路掉到 3072×2304 = 7.1MP —— 用户选 12MP 拍出来只有 7.1MP 就是这个。
        // 给 15% 容差，把标签取整的误差吃回来；同时仍能挡住 50MP 那类档位。
        val limit = if (maxMp > 0) maxMp * 1_150_000L else Long.MAX_VALUE
        val fit = pool.filter { it.width.toLong() * it.height <= limit }
        fit.maxByOrNull { it.width.toLong() * it.height }?.let {
            Diagnostics.log("cam", "选尺寸 画幅=${"%.3f".format(want)} 档位=${if (maxMp > 0) "${maxMp}MP" else "最高"} " +
                "候选=${pool.size} 命中 ${it.width}×${it.height} (${"%.1f".format(it.width.toLong() * it.height / 1e6)}MP)")
            return it
        }
        // 档位比这颗 sensor 的任何一档都小（例如手选 2MP）：取像素最接近的那一档，
        // 而不是退回最小尺寸 —— 后者会莫名其妙给出一张 640×480。
        val target = maxMp * 1_000_000L
        return pool.minByOrNull { abs(it.width.toLong() * it.height - target) }!!
    }
}
