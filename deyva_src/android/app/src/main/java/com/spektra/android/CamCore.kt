package com.spektra.android

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.StreamConfigurationMap
import android.util.Size
import com.hinnka.mycamera.camera.HighResolutionHelper
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * 相机的地基：这台机器上到底有哪几颗镜头，各自是什么参数。
 *
 * ## 一件事只在一个地方定义
 *
 * "1× 是哪颗"以前算成"最接近 26 mm 的那颗"，于是 14 mm 的超广角被当成主摄，
 * 界面上的 0.6× 实际上是 1×。这里改成和系统相机一样的口径：
 *
 *     **1× = 这个朝向在 `cameraIdList` 里出现的第一颗**
 *
 * 其余镜头的倍率都是"等效焦距 ÷ 基准焦距"，超广角自然是 0.5–0.7，长焦是 2–5。
 *
 * ## 三路枚举
 *
 *  1. 公开的 `cameraIdList`
 *  2. 硬探 0–5（三星再补 52/54/56/58）—— 有些厂商把广角/长焦藏在看不见的 id 上
 *  3. 逻辑相机的 `physicalCameraIds` —— 多摄的物理子头，要绑到 `OutputConfiguration` 上才用得到
 */
data class Lens(
    /** 用来 `openCamera()` 的 id（逻辑相机）。 */
    val openId: String,
    /** 要绑定的物理子相机 id；null 表示直接开这颗。 */
    val physicalId: String?,
    val facing: Int,
    val role: LensRole,
    val focalMm: Float,
    val equivMm: Float,
    val aperture: Float,
    val sensorOrientation: Int,
    val sensorW: Float,
    val sensorH: Float,
    val isoRange: IntRange,
    val shutterRange: LongRange,
    val minFocusDiopter: Float,
    val minZoom: Float,
    val maxZoom: Float,
    val manualSensor: Boolean,
    val manualFocus: Boolean,
    val hasFlash: Boolean,
    val privateIds: List<String>,
    val jpegSizes: List<Size>,
    val previewSizes: List<Size>,
    /** 相对这个朝向 1× 的倍率（超广角 < 1，长焦 > 1）。 */
    val intrinsicZoom: Float,
) {
    /** 能不能绑物理子相机（绑不上就退回逻辑相机 + 变焦比）。 */
    val bindable: Boolean get() = physicalId != null

    /** 唯一键：同一个逻辑相机下的不同物理头必须区分开，否则换档会被当成"没变"。 */
    val key: String get() = if (physicalId != null) "$openId/$physicalId" else openId

    val focalText: String get() = if (focalMm > 0f) "${fmt(focalMm, 1)}mm" else "—"

    val equivText: String get() = if (equivMm > 0f) "${fmt(equivMm, 0)}mm" else "—"

    val apertureText: String get() = if (aperture > 0f) "f/${fmt(aperture, 1)}" else "—"

    val zoomText: String get() = CamOpticsLabels.zoomLabel(intrinsicZoom)

    val summary: String
        get() = "${role.text} $zoomText $equivText" +
            (if (bindable) " · $openId/$physicalId" else " · $openId")

    /** 同一朝向、焦距几乎一样的两颗，视为同一颗（避免"主摄"出现两次）。 */
    fun sameOptics(other: Lens): Boolean {
        if (facing != other.facing) return false
        if (equivMm <= 0f || other.equivMm <= 0f) return key == other.key
        val a = intrinsicZoom.coerceAtLeast(0.01f)
        val b = other.intrinsicZoom.coerceAtLeast(0.01f)
        return abs(ln(a / b)) < 0.02f
    }

    override fun toString(): String = summary

    private fun fmt(v: Float, digits: Int): String =
        String.format(java.util.Locale.US, "%.${digits}f", v)
}

enum class LensRole(val text: String) {
    ULTRA("超广角"),
    MAIN("主摄"),
    TELE("长焦"),
    MACRO("微距"),
    FRONT("前摄"),
}

/**
 * 一次扫描的结果。
 *
 * [baseBackEquiv] / [baseFrontEquiv] 是每个朝向的 1× 基准焦距 —— 只记这两个数，
 * "哪颗是 1×" 由它反查，而不是在各处各写一套规则。
 */
class CamScan(
    val lenses: List<Lens>,
    val baseBackEquiv: Float,
    val baseFrontEquiv: Float,
) {
    fun of(facing: Int): List<Lens> = lenses.filter { it.facing == facing }

    /** 焦段胶囊上那一串档位：按倍率从广到长排。 */
    fun anchors(facing: Int): List<Lens> = of(facing).sortedBy { it.intrinsicZoom }

    fun base(facing: Int): Lens? {
        val list = of(facing)
        if (list.isEmpty()) return null
        val e = if (facing == CameraCharacteristics.LENS_FACING_FRONT) baseFrontEquiv else baseBackEquiv
        // 优先"能直接开"的那颗：绑定物理头多一次失败机会
        return list.firstOrNull { it.physicalId == null && e > 0f && abs(it.equivMm - e) < 0.6f }
            ?: list.firstOrNull { e > 0f && abs(it.equivMm - e) < 0.6f }
            ?: list.firstOrNull { it.physicalId == null }
            ?: list.first()
    }
}

object CamProbe {

    private const val MACRO_DIOPTER = 30f
    private const val PREFS = "lab_prefs"
    private const val KEY_CUSTOM_LENSES = "custom_lens_ids"
    private const val KEY_FAILED_LENSES = "failed_lens_keys"

    fun loadCustomLensIds(ctx: Context): Set<String> =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_CUSTOM_LENSES, emptySet()) ?: emptySet()

    fun addCustomLensId(ctx: Context, id: String): Boolean {
        val v = id.trim()
        if (v.isEmpty() || !v.all { it.isDigit() }) return false
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val next = loadCustomLensIds(ctx) + v
        prefs.edit().putStringSet(KEY_CUSTOM_LENSES, next).apply()
        return true
    }

    fun removeCustomLensId(ctx: Context, id: String) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(KEY_CUSTOM_LENSES, loadCustomLensIds(ctx) - id).apply()
    }

    fun failedLensKeys(ctx: Context): Set<String> =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_FAILED_LENSES, emptySet()) ?: emptySet()

    fun blacklistLens(ctx: Context, key: String) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(KEY_FAILED_LENSES, failedLensKeys(ctx) + key).apply()
    }

    fun clearBlacklist(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY_FAILED_LENSES, emptySet()).apply()
    }

    private fun customIdAvailable(mgr: CameraManager, id: String): Boolean = runCatching {
        val ch = mgr.getCameraCharacteristics(id)
        ch.get(CameraCharacteristics.LENS_FACING) ?: return@runCatching false
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: return@runCatching false
        !map.getOutputSizes(ImageFormat.JPEG).isNullOrEmpty()
    }.getOrDefault(false)      // 3.3 cm，专用微距镜头的门槛

    /**
     * 这台机器能出的 JPEG 尺寸，**含高像素档**。
     *
     * 关键在这一步：从 API 21 起，主摄的 48MP / 50MP / 64MP / 108MP 那一档不在
     * `getOutputSizes()` 里，而是被挪进了 `getHighResolutionOutputSizes()`。
     * 只看前者的话，一亿像素的机器也只上报 12MP —— 界面显示 12MP 封顶、照片也只有
     * 12MP，用户的感觉就是"根本没接上手机自己的像素"。
     *
     * 两个来源合并后按面积降序，高像素在前。反射失败就只留常规档，不影响预览。
     */
    fun jpegSizesOf(map: StreamConfigurationMap?): List<Size> {
        val normal = runCatching {
            map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
        }.getOrDefault(emptyList())
        val highRes = runCatching {
            val m = map?.javaClass?.getMethod(
                "getHighResolutionOutputSizes", Int::class.javaPrimitiveType
            ) ?: return@runCatching emptyList<Size>()
            @Suppress("UNCHECKED_CAST")
            ((m.invoke(map, ImageFormat.JPEG) as? Array<Size>)?.toList().orEmpty())
        }.getOrDefault(emptyList())
        return (normal + highRes)
            .filter { it.width > 0 && it.height > 0 }
            .distinctBy { it.width to it.height }
            .sortedByDescending { it.width.toLong() * it.height }
    }

    /**
     * 厂商私有 key 里的高像素档（照搬上游 HighResolutionHelper）。
     *
     * 小米 / 高通 QCFA 这类 50MP 传感器，标准 `getOutputSizes` 和
     * `getHighResolutionOutputSizes` 都只给 binning 后的 4096×3072；
     * 真正全像素的 8192×6144 只写在 `xiaomi.scaler.availableStreamConfigurations`
     * 和 `org.codeaurora.qcamera3.quadra_cfa.availableStreamConfigurations` 里。
     *
     * HAL stream config 中 JPEG 的 format 码是 33 (HAL_PIXEL_FORMAT_BLOB)，
     * 而 ImageFormat.JPEG 是 256；YUV_420_888 两边都是 35。
     *
     * **实测警示（2026-12-24，小米 QCFA 50MP）**：私有 key 声明 8192×6144 且
     * Camera2 会话配置成功，但无论 YUV 还是 JPEG 流，实际出帧都被 HAL 静默降到
     * 预览尺寸 1440×1920。因此本函数只用于能力探测，不要并入 [jpegSizesOf]
     * 或拍照尺寸列表。上游 PhotonCamera 1.17.1.1 同样只用标准 API，最高也是 12MP 档。
     */
    fun highResSizesOf(ch: CameraCharacteristics, halFormats: Set<Int>): List<Size> =
        runCatching {
            HighResolutionHelper.getHighResolutionConfigs(ch, 1L)
                .filter { it.format in halFormats && it.size.width > 0 && it.size.height > 0 }
                .map { it.size }
                .distinctBy { it.width to it.height }
                .sortedByDescending { it.width.toLong() * it.height }
        }.getOrDefault(emptyList())

    fun scan(ctx: Context): CamScan {
        val mgr = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val ids = runCatching { mgr.cameraIdList.toList() }.getOrDefault(emptyList()).toMutableList()
        // 第二路枚举：有些厂商把超广角/长焦挂在 cameraIdList 看不见的 id 上（`openCamera("2")`
        // 却能开）。这里按 0..5 硬试一轮，三星再补 52/54/56/58。
        val hidden = runCatching { CamVendor.probeHiddenIds(mgr, ids.toSet()) }
            .getOrDefault(emptyList())
        if (hidden.isNotEmpty()) {
            Diagnostics.log("cam", "隐藏 camera id 命中：${hidden.joinToString()}")
            ids += hidden
        }
        val custom = loadCustomLensIds(ctx).filter { it !in ids && customIdAvailable(mgr, it) }
        if (custom.isNotEmpty()) {
            Diagnostics.log("cam", "自定义 camera id 命中：${custom.joinToString()}")
            ids += custom
        }

        val chars = LinkedHashMap<String, CameraCharacteristics>()
        for (id in ids) {
            val ch = runCatching { mgr.getCameraCharacteristics(id) }.getOrNull() ?: continue
            chars[id] = ch
        }

        var baseBack = 0f
        var baseFront = 0f
        // 先把每个朝向的"第一颗"定成 1× 基准。顺序就是 cameraIdList 的顺序。
        for ((_, ch) in chars) {
            val facing = ch.get(CameraCharacteristics.LENS_FACING) ?: continue
            val eq = equivOf(ch)
            if (eq <= 0f) continue
            when (facing) {
                CameraCharacteristics.LENS_FACING_BACK -> if (baseBack <= 0f) baseBack = eq
                CameraCharacteristics.LENS_FACING_FRONT -> if (baseFront <= 0f) baseFront = eq
            }
        }

        val found = ArrayList<Lens>()
        for ((id, ch) in chars) {
            val facing = ch.get(CameraCharacteristics.LENS_FACING) ?: continue
            if (facing != CameraCharacteristics.LENS_FACING_BACK &&
                facing != CameraCharacteristics.LENS_FACING_FRONT
            ) continue
            val base = if (facing == CameraCharacteristics.LENS_FACING_FRONT) baseFront else baseBack
            val flash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            found += build(mgr, id, null, ch, facing, base, flash)

            // 第三路：逻辑多摄的物理子头。绑上它才能真的"只用这颗 sensor"，
            // 否则 HAL 会自己在你和长焦之间来回切。
            val phys = runCatching { ch.physicalCameraIds.toList() }.getOrDefault(emptyList())
            for (pid in phys) {
                if (pid == id) continue
                val pch = runCatching { mgr.getCameraCharacteristics(pid) }.getOrNull() ?: continue
                val pf = pch.get(CameraCharacteristics.LENS_FACING) ?: facing
                if (pf != facing) continue
                // 有的物理子头在 characteristics 里不给自己出流能力（只能被逻辑相机间接用）。
                // 拿它去建会话必然 configure 失败，所以这里就先筛掉，别让它占一个焦段档。
                if (pch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) == null) continue
                // 物理子相机往往不上报闪光灯（它只是 sensor），继承逻辑相机的那一位。
                // 少了这一句，绑到长焦之后闪光灯按钮会变灰 —— 这正是"闪光灯不可用"的一种成因。
                found += build(mgr, id, pid, pch, facing, base, flash)
            }
        }

        val failed = failedLensKeys(ctx)
        val usable = found.filterNot { it.key in failed }
        if (usable.size != found.size) {
            Diagnostics.log("cam", "已跳过失效镜头 ${found.size - usable.size} 颗")
        }
        // 去重：同一朝向、焦距差 <2% 的只留一颗，**直开的优先**。
        // 直开的少一次 setPhysicalCameraId 失败的机会，能用就用它。
        val deduped = ArrayList<Lens>(usable.size)
        for (l in usable.sortedBy { if (it.physicalId == null) 0 else 1 }) {
            val dup = deduped.indexOfFirst { it.sameOptics(l) }
            if (dup < 0) deduped += l
        }

        val ordered = deduped.sortedWith(
            compareBy({ it.facing }, { it.intrinsicZoom }, { it.physicalId == null })
        )
        Diagnostics.log(
            "cam",
            "扫描 ${ordered.size} 颗：" + ordered.joinToString(" | ") {
                "${it.summary} ${it.focalText} ISO${it.isoRange.first}-${it.isoRange.last} " +
                    "闪光=${it.hasFlash} " +
                    "JPEG${it.jpegSizes.firstOrNull()?.let { s -> "${s.width}x${s.height}" } ?: "—"}"
            }
        )
        return CamScan(ordered, baseBack, baseFront)
    }

    private fun build(
        mgr: CameraManager,
        openId: String,
        physical: String?,
        ch: CameraCharacteristics,
        facing: Int,
        base: Float,
        parentFlash: Boolean,
    ): Lens {
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val previewSizes = runCatching {
            map?.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
        }.getOrDefault(emptyList()).sortedByDescending { it.width.toLong() * it.height }
        // 高像素档只认标准 API（含 getHighResolutionOutputSizes）—— 见 [jpegSizesOf]。
        // 厂商私有 key 里的 50MP 档（如 8192×6144）实测 HAL 会在出帧时静默降到预览尺寸，
        // 不能作为拍照尺寸暴露给用户，否则「最高」档反而拍出 2.7MP 废片。
        val jpegSizes = jpegSizesOf(map)

        val iso = ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            ?.let { it.lower..it.upper } ?: (100..3200)
        val shutter = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            ?.let { it.lower..it.upper } ?: (1_000L..1_000_000_000L)
        val minFocus = ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val zoomRange = ch.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        val digital = ch.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        val manualSensor = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
        val afModes = ch.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
        val manualFocus = minFocus > 0f && afModes.contains(CaptureRequest.CONTROL_AF_MODE_OFF)
        val flash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true || parentFlash
        val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f
        val ap = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull() ?: 0f
        val phys = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val eq = equivOf(ch)

        val intrinsic = if (base > 0f && eq > 0f) eq / base else 1f
        val role = when {
            facing == CameraCharacteristics.LENS_FACING_FRONT -> LensRole.FRONT
            minFocus >= MACRO_DIOPTER -> LensRole.MACRO
            intrinsic < 0.8f -> LensRole.ULTRA
            intrinsic > 1.4f -> LensRole.TELE
            else -> LensRole.MAIN
        }

        return Lens(
            openId = openId,
            physicalId = physical,
            facing = facing,
            role = role,
            focalMm = focal,
            equivMm = eq,
            aperture = ap,
            sensorOrientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
            sensorW = phys?.width ?: 0f,
            sensorH = phys?.height ?: 0f,
            isoRange = iso,
            shutterRange = shutter,
            minFocusDiopter = minFocus,
            minZoom = zoomRange?.lower ?: 1f,
            maxZoom = zoomRange?.upper ?: digital,
            manualSensor = manualSensor,
            manualFocus = manualFocus,
            hasFlash = flash,
            privateIds = runCatching { ch.physicalCameraIds.toList() }.getOrDefault(emptyList()),
            jpegSizes = jpegSizes,
            previewSizes = previewSizes,
            intrinsicZoom = intrinsic,
        )
    }

    /** 35 mm 等效焦距 = 物理焦距 × 43.2666 / 传感器对角线。 */
    fun equivOf(ch: CameraCharacteristics): Float {
        val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            ?: return 0f
        val size = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return 0f
        if (size.width <= 0f || size.height <= 0f) return 0f
        val diag = sqrt(size.width * size.width + size.height * size.height)
        if (diag <= 0f) return 0f
        return focal * 43.2666f / diag
    }
}

/**
 * 一次会话的能力快照。界面上的每一格参数都先来这里问"这台机器到底支不支持"，
 * 不支持就明确显示"不支持"，而不是给一个拖了没反应的标尺。
 */
class CamCaps(
    val lens: Lens,
    val previewSize: Size,
    val captureSizes: List<Size>,
    val evRange: IntRange,
    val evStep: Float,
    val isoRange: IntRange,
    val shutterRange: LongRange,
    val minFocusDiopter: Float,
    val maxZoom: Float,
    val manualSensor: Boolean,
    val manualFocus: Boolean,
    val supportsRaw: Boolean,
    val awbModes: List<Int>,
    val sensorOrientation: Int,
    val activeArray: Rect?,
    /** 这颗镜头有光学防抖。拍照时开 OIS 能把 1/15–1/30 s 的糊片救回来一大半。 */
    val ois: Boolean = false,
    /** 支持视频防抖（部分机器把它当"电子防抖"通道，静帧也能吃到多帧对齐）。 */
    val videoStab: Boolean = false,
    /**
     * 可用的 `AE_TARGET_FPS_RANGE`。
     *
     * 长焦的果冻效应来自逐行读出：能请求 60 fps 的机型，HAL 就得换一个更快读出的
     * sensor 模式，斜切随之减半。这里把它报上来，引擎按镜头倍率决定用不用。
     */
    val fpsRanges: List<IntRange> = emptyList(),
)

/** 闪光灯的三档。落到 Camera2 上是「闪光模式 + AE 模式 + 预闪测光」三块的组合。 */
object CamFlash {
    const val OFF = 0
    const val AUTO = 1
    const val ON = 2
}

/** 界面上的文字换算（倍率、画幅）。放在一起免得三处各写一份格式。 */
object CamOpticsLabels {

    fun zoomLabel(ratio: Float): String {
        if (ratio <= 0f) return "—"
        val r = if (ratio < 0.1f) 0.1f else ratio
        return if (abs(r - r.toInt()) < 0.06f) "${r.toInt()}×"
        else String.format(java.util.Locale.US, "%.1f×", r)
    }

    fun aspectLabel(a: Float): String = when {
        abs(a - 4f / 3f) < 0.02f -> "4:3"
        abs(a - 16f / 9f) < 0.02f -> "16:9"
        abs(a - 1f) < 0.02f -> "1:1"
        abs(a - 65f / 24f) < 0.02f -> "XPAN"
        abs(a - 21f / 9f) < 0.02f -> "21:9"
        abs(a - 3f / 4f) < 0.02f -> "3:4"
        abs(a - 9f / 16f) < 0.02f -> "9:16"
        else -> String.format(java.util.Locale.US, "%.2f:1", a)
    }
}
