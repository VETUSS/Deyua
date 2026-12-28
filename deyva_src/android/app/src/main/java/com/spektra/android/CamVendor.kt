package com.spektra.android

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.util.Size

/**
 * 厂商接入层。
 *
 * ## 为什么需要这一层
 *
 * Camera2 的标准 API 只描述"一部手机有两个相机（后置/前置）"。超广角、长焦、微距这三颗
 * 在标准 API 里**根本不存在**：它们要么藏在 `physicalCameraIds` 里（走逻辑相机的多摄绑定），
 * 要么连 `cameraIdList` 都不给，只能靠试 id 试出来。
 *
 * 高像素（48MP/50MP/108MP/200MP）同理：`STREAM_CONFIGURATION_MAP.getOutputSizes(JPEG)`
 * 只会给出 12MP 左右的那组，真正的高像素尺寸写在厂商自己的 key 里，key 名各家不同：
 *
 *  · 三星  `samsung.android.scaler.availablePictureStreamConfigurations`
 *  · 小米  `xiaomi.scaler.availableStreamConfigurations`（还有 `com.xiaomi.…` 两种前缀）
 *  · 华为  `com.huawei.device.capabilities.hwStreamConfigurations`
 *  · OPPO  `com.oplus.scaler.availablePictureStreamConfigurations`
 *  · vivo  `vivo.control.image_sizes`
 *  · 魅族  `com.meizu.scaler.availableStreamConfigurations`
 *
 * 这些 key 的共同点：**没有对应的公开常量**，只能用
 * `new CameraCharacteristics.Key(String, Class)` 反射构造出来再读。值是 `int[]`，
 * 每 4 个元素一组 `[format, width, height, isInput]`。
 *
 * ## 探测隐藏 camera id
 *
 * 有些机型（小米、OPPO 居多）把超广角/长焦暴露成 `cameraIdList` 里看不见、但
 * `openCamera("2")` 能打开的 id。做法是硬试 `"0"…"5"`，三星再补 `52/54/56/58`
 * （三星的隐藏 id 段位比较特殊）。华为/荣耀试了会拖慢启动且几乎无用，直接跳过。
 *
 * 探测只在**后台线程**做一次，结果缓存 —— 每次进相机都试一轮会让取景器延迟一秒多。
 */
object CamVendor {

    enum class Kind { SAMSUNG, XIAOMI, HUAWEI, HONOR, OPPO, ONEPLUS, REALME, VIVO, IQOO, MEIZU, GOOGLE, MOTOROLA, TECNO, INFINIX, OTHER }

    val kind: Kind by lazy { resolveKind() }

    /** 界面/日志里用的厂商名。 */
    val label: String get() = when (kind) {
        Kind.SAMSUNG -> "三星"
        Kind.XIAOMI -> "小米"
        Kind.HUAWEI -> "华为"
        Kind.HONOR -> "荣耀"
        Kind.OPPO -> "OPPO"
        Kind.ONEPLUS -> "一加"
        Kind.REALME -> "realme"
        Kind.VIVO -> "vivo"
        Kind.IQOO -> "iQOO"
        Kind.MEIZU -> "魅族"
        Kind.GOOGLE -> "Pixel"
        Kind.MOTOROLA -> "moto"
        Kind.TECNO -> "TECNO"
        Kind.INFINIX -> "Infinix"
        Kind.OTHER -> "通用"
    }

    /** 试隐藏 id 会不会有收获 —— 华为/荣耀基本没有，试了白等。 */
    private val probeWorthwhile: Boolean
        get() = kind != Kind.HUAWEI && kind != Kind.HONOR &&
            (kind != Kind.VIVO || Build.MODEL !in VIVO_SKIP_PROBE_MODELS)

    /** 照搬上游 CameraDiscovery：这些 vivo 机型探测不存在的 camera id 会崩。 */
    private val VIVO_SKIP_PROBE_MODELS = setOf("V1914A", "V2023EA")

    /**
     * 反射读 `android.os.SystemProperties.get()`。
     *
     * 这条通道比 `Build.MANUFACTURER` 有用得多：市场名、平台代号这些只在私有属性里，
     * 比如 `ro.vivo.market.name`（vivo 把 iQOO 也塞在这里）、`ro.vendor.oplus.market.name`、
     * `ro.board.platform`（高通/联发科）。有些 ROM 也把 `ro.build.version.…` 改成鸿蒙标识。
     *
     * 读不到就返回 null，绝不抛 —— 这是隐藏 API，某些版本已经限制反射。
     */
    private val sysPropGet: ((String) -> String?)? by lazy {
        runCatching {
            val cls = Class.forName("android.os.SystemProperties")
            val get = cls.getMethod("get", String::class.java)
            val fn: (String) -> String? = { k ->
                runCatching { get.invoke(null, k) as? String }.getOrNull()
            }
            fn
        }.getOrNull()
    }

    /** 读一条系统私有属性（读不到返回 null）。 */
    fun prop(name: String): String? = sysPropGet?.invoke(name)?.takeIf { it.isNotBlank() }

    /** 平台代号：高通 / 联发科 / 三星 / 海思。 */
    val platform: String by lazy {
        val board = (prop("ro.board.platform") ?: Build.BOARD ?: "").lowercase()
        val hw = (Build.HARDWARE ?: "").lowercase()
        val all = "$board $hw"
        when {
            all.contains("qcom") || all.contains("qti") || all.contains("sm8") ||
                listOf("kona", "lahaina", "taro", "kalama", "pineapple", "waipio",
                    "cape", "blair", "holi", "parrot", "sun").any { board.contains(it) } -> "高通"
            all.contains("mt") || all.contains("mediatek") || all.contains("dimensity") -> "联发科"
            all.contains("exynos") || all.contains("universal") || all.contains("erdv") -> "三星"
            all.contains("kirin") || all.contains("hi3") -> "海思"
            else -> "未知"
        }
    }

    private fun resolveKind(): Kind {
        val m = (Build.MANUFACTURER ?: "").lowercase()
        val b = (Build.BRAND ?: "").lowercase()
        // 市场名比 Build 里的品牌更准：vivo 的 iQOO 走 ro.vivo.market.name，
        // OPPO 的一加/realme 走 ro.vendor.oplus.market.name
        val market = (
            (prop("ro.vivo.market.name") ?: "") + " " +
                (prop("ro.vendor.oplus.market.name") ?: "") + " " +
                (prop("ro.product.marketname") ?: "")
            ).lowercase()
        val s = "$m $b $market"
        return when {
            s.contains("samsung") -> Kind.SAMSUNG
            s.contains("xiaomi") || s.contains("redmi") || s.contains("poco") -> Kind.XIAOMI
            s.contains("honor") -> Kind.HONOR
            s.contains("huawei") -> Kind.HUAWEI
            s.contains("oneplus") -> Kind.ONEPLUS
            s.contains("realme") -> Kind.REALME
            s.contains("oppo") || s.contains("oplus") -> Kind.OPPO
            s.contains("iqoo") -> Kind.IQOO
            s.contains("vivo") -> Kind.VIVO
            s.contains("meizu") -> Kind.MEIZU
            s.contains("google") -> Kind.GOOGLE
            s.contains("motorola") || s.contains("moto") -> Kind.MOTOROLA
            s.contains("tecno") -> Kind.TECNO
            s.contains("infinix") -> Kind.INFINIX
            else -> Kind.OTHER
        }
    }

    // ---------------------------------------------------------------- 反射读私有 key

    /**
     * `CameraCharacteristics.Key` 的构造器是 package-private 的，拿不到常量就得反射造一个。
     * 只造一次，失败就永久返回 null（某些 ROM 把构造器也藏了）。
     */
    private val ccKeyCtor by lazy {
        runCatching {
            CameraCharacteristics.Key::class.java
                .getDeclaredConstructor(String::class.java, Class::class.java)
                .apply { isAccessible = true }
        }.getOrNull()
    }

    @Suppress("UNCHECKED_CAST")
    fun intArray(ch: CameraCharacteristics, name: String): IntArray? = runCatching {
        val ctor = ccKeyCtor ?: return null
        val key = ctor.newInstance(name, IntArray::class.java) as CameraCharacteristics.Key<IntArray>
        ch.get(key)?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    /** 读私有标量（Int / Byte 都按 Int 取）。 */
    @Suppress("UNCHECKED_CAST")
    fun intValue(ch: CameraCharacteristics, name: String): Int? = runCatching {
        val ctor = ccKeyCtor ?: return null
        val asInt = ctor.newInstance(name, Int::class.java) as CameraCharacteristics.Key<Int>
        ch.get(asInt) ?: runCatching {
            val asByte = ctor.newInstance(name, Byte::class.java) as CameraCharacteristics.Key<Byte>
            ch.get(asByte)?.toInt()
        }.getOrNull()
    }.getOrNull()

    // ---------------------------------------------------------------- 私有流配置

    /** 一条厂商私有流声明。 */
    data class VendorStream(val source: String, val format: Int, val width: Int, val height: Int, val input: Boolean) {
        val mp: Double get() = width.toLong() * height / 1_000_000.0
    }

    /** 各家声明"能出多大的图"用的 key。顺序无所谓，读不到就跳过。 */
    private fun streamKeys(k: Kind): List<String> = when (k) {
        Kind.SAMSUNG -> listOf(
            "samsung.android.scaler.availablePreviewStreamConfigurations",
            "samsung.android.scaler.availablePictureStreamConfigurations",
            "samsung.android.scaler.availableFullPreviewStreamConfigurations",
            "samsung.android.scaler.availableFullPictureStreamConfigurations",
            "samsung.android.scaler.availableCropPreviewStreamConfigurations",
            "samsung.android.scaler.availableCropPictureStreamConfigurations",
            "samsung.android.scaler.availableSuperNightRawStreamConfigurations",
            "samsung.android.scaler.availableSuperResolutionRawStreamConfigurations",
            "samsung.android.scaler.availableTetraPictureStreamConfigurations",
            "samsung.android.scaler.availableSubPictureStreamConfigurations",
        )
        // 小米有两套前缀（`xiaomi.` 与 `com.xiaomi.`），不同 ROM 版本只认其中一套，
        // 所以两套都要试。这份清单照抄自 PhotonCamera 的 HighResolutionHelper，
        // 那是一个已经在大量真机上跑过的列表，不要自己删减。
        Kind.XIAOMI -> listOf(
            "com.xiaomi.scaler.availableStreamConfigurations",
            "com.xiaomi.scaler.availableSuperResolutionStreamConfigurations",
            "com.xiaomi.camera.extension.night_availableStreamConfigurations",
            "com.xiaomi.camera.extension.auto_availableStreamConfigurations",
            "com.xiaomi.camera.extension.bokeh_availableStreamConfigurations",
            "com.xiaomi.camera.extension.beauty_availableStreamConfigurations",
            "com.xiaomi.camera.extension.hdr_availableStreamConfigurations",
            "xiaomi.scaler.availableStreamConfigurations",
            "xiaomi.scaler.availableHeicStreamConfigurations",
            "xiaomi.scaler.availableLimitStreamConfigurations",
            "xiaomi.scaler.availableSuperResolutionStreamConfigurations",
        )
        Kind.HUAWEI, Kind.HONOR -> listOf(
            "com.huawei.device.capabilities.hwCaptureRawStreamConfigurations",
            "com.huawei.device.capabilities.hwAvailableDepthStreamConfigurations",
            "com.huawei.device.capabilities.hwStreamConfigurations",
            "com.huawei.device.capabilities.HighPixelCallbackStreamSize",
        )
        Kind.OPPO, Kind.ONEPLUS, Kind.REALME -> listOf(
            "com.oplus.scaler.availableStreamConfigurations",
            "com.oplus.scaler.availablePictureStreamConfigurations",
            "com.oplus.scaler.availablePreviewStreamConfigurations",
            "com.oplus.scaler.availableVideoStreamConfigurations",
            "com.oplus.high.picturesize",
            "com.oplus.custom.jpeg.size",
            "com.oplus.upscale.input.size",
            "com.oplus.upscale.output.size",
        )
        Kind.VIVO, Kind.IQOO -> listOf(
            "vivo.control.image_sizes",
            "vivo.scaler.availableStreamConfigurations",
            "com.vivo.scaler.availableStreamConfigurations",
        )
        Kind.MEIZU -> listOf(
            "com.meizu.scaler.availableStreamConfigurations",
            "com.meizu.scaler.availableSuperResolutionStreamConfigurations",
        )
        Kind.TECNO, Kind.INFINIX -> listOf(
            "com.addParameters.availableStreamConfigurations",
            "com.sensor.info.availableStreamConfigurations",
        )
        // Pixel 走标准 API 就能拿到高像素，没有私有 key
        Kind.GOOGLE, Kind.MOTOROLA, Kind.OTHER -> emptyList()
    }

    /**
     * 解析厂商私有流配置。
     *
     * 值的布局是 `[format, width, height, isInput]` 反复，但个别厂商（尤其 OPPO 的
     * `com.oplus.custom.jpeg.size`）只给 `[width, height]` 二元组。所以这里两种都试：
     * 先按 4 元组走一遍，如果整段都解不出合法尺寸，再按 2 元组走。
     */
    fun vendorStreams(ch: CameraCharacteristics): List<VendorStream> {
        val out = ArrayList<VendorStream>()
        val hit = ArrayList<String>()
        for (name in streamKeys(kind)) {
            val arr = intArray(ch, name) ?: continue
            val quad = parseQuads(arr, name)
            if (quad.isNotEmpty()) {
                hit += "$name(${arr.size})"
                out += quad
                continue
            }
            val pairs = parsePairs(arr, name)
            if (pairs.isNotEmpty()) hit += "$name(${arr.size})"
            out += pairs
        }
        if (out.isEmpty()) {
            Diagnostics.log("cam", "私有流配置：$kind 下 ${streamKeys(kind).size} 个 key 全部未命中")
        } else {
            Diagnostics.log("cam", "私有流配置命中：${hit.joinToString()}")
        }
        return out.distinctBy { "${it.format}:${it.width}x${it.height}" }
    }

    private fun plausible(w: Int, h: Int): Boolean =
        w in 320..20000 && h in 240..20000

    private fun parseQuads(arr: IntArray, name: String): List<VendorStream> {
        val out = ArrayList<VendorStream>()
        var i = 0
        while (i + 3 < arr.size) {
            val f = arr[i]
            val w = arr[i + 1]
            val h = arr[i + 2]
            val input = arr[i + 3] != 0
            // format 必须是已知的 ImageFormat 量级，否则说明这组不是四元组布局
            if (f in 1..0x100 && plausible(w, h)) out += VendorStream(name, f, w, h, input)
            i += 4
        }
        return if (out.size * 4 >= arr.size / 2) out else emptyList()
    }

    private fun parsePairs(arr: IntArray, name: String): List<VendorStream> {
        val out = ArrayList<VendorStream>()
        var i = 0
        while (i + 1 < arr.size) {
            val w = arr[i]
            val h = arr[i + 1]
            if (plausible(w, h)) out += VendorStream(name, 256 /* JPEG */, w, h, false)
            i += 2
        }
        return out
    }

    /** 厂商声明的高像素 JPEG 尺寸（超过 20MP 的那些，标准 API 里看不到）。 */
    fun highResSizes(ch: CameraCharacteristics): List<Size> =
        vendorStreams(ch)
            .filter { it.format == 256 && !it.input && it.mp >= 20.0 }
            .map { Size(it.width, it.height) }
            .distinct()

    // ---------------------------------------------------------------- 隐藏 camera id

    /**
     * 试出 `cameraIdList` 里看不见、但能打开的 id。
     *
     * 判据三步，缺一不可（否则会把深度相机、单色辅助相机当成镜头）：
     *  1. 有 `BACKWARD_COMPATIBLE` 能力位 —— 表示它能当普通相机用；
     *  2. 能出 JPEG —— 光有 YUV 的是分析用相机；
     *  3. 有焦距和传感器尺寸 —— 深度相机没有这些。
     */
    fun probeHiddenIds(cam: CameraManager, known: Set<String>): List<String> {
        if (!probeWorthwhile) return emptyList()
        val candidates = ArrayList<Int>().apply {
            addAll(0..5)
            // 三星的隐藏 id 在 50 段
            if (kind == Kind.SAMSUNG) addAll(listOf(52, 54, 56, 58))
        }
        val out = ArrayList<String>()
        for (n in candidates) {
            val id = n.toString()
            if (id in known) continue
            val ok = runCatching {
                val ch = cam.getCameraCharacteristics(id)
                val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                    ?: return@runCatching false
                if (!caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)) {
                    return@runCatching false
                }
                val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?: return@runCatching false
                if (map.getOutputSizes(android.graphics.ImageFormat.JPEG).isNullOrEmpty()) {
                    return@runCatching false
                }
                val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                    ?: return@runCatching false
                val phys = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    ?: return@runCatching false
                focal > 0f && phys.width > 0f && phys.height > 0f
            }.getOrDefault(false)
            if (ok) out += id
        }
        return out
    }

    // ---------------------------------------------------------------- 私有开关

    /**
     * 一个可以下发的厂商私有键。
     *
     * [byte] 表示值类型是 byte 而不是 int —— 类型给错 `Builder.set` 会直接抛。
     * [session] 表示它是**会话级**参数（`availableSessionKeys` 里那一类）：
     * 只能通过 `SessionConfiguration.setSessionParameters` 下发，且改了必须重建会话才生效。
     * 高通 CAF 的 `EnableInsensorZoom` 就在这一类里。
     */
    data class Tweak(
        val id: String,
        val name: String,
        val key: String,
        val byte: Boolean = false,
        val session: Boolean = false,
        val value: Int,
        val hint: String,
    )

    /**
     * 是不是高通平台。
     *
     * 为什么要判断这个：`availableSessionKeys` 和 `CaptureRequest.Key.name` 在公开的
     * android.jar 里都是隐藏的，运行时才能拿到，编译期无法据此判断"某个私有 key 存不存在"。
     * 而 ISZ、sensor mode 这类 key **只在高通 HAL 上有**，平台判断比"试读"更可靠
     * （session 级 key 用 characteristics.get 永远读不到，试读必然失败）。
     */
    private val isQualcomm: Boolean by lazy {
        val hw = (Build.HARDWARE ?: "").lowercase()
        val board = (Build.BOARD ?: "").lowercase()
        val soc = if (Build.VERSION.SDK_INT >= 31) (Build.SOC_MODEL ?: "").lowercase() else ""
        val all = "$hw $board $soc"
        all.contains("qcom") || all.contains("qualcomm") || all.contains("sm8") ||
            listOf("kona", "lahaina", "taro", "kalama", "pineapple", "sun", "seraph",
                "waipio", "cape", "blair", "holi", "parrot").any { hw.contains(it) }
    }

    /**
     * 问 HAL：这条请求级私有 key 到底认不认。
     *
     * `CaptureRequest.Key.getName()` 是隐藏方法，反射拿不到就退回"试读值"这条路。
     * 这一问很关键 —— PhotonCamera 之所以硬塞私钥不崩，就是因为它在下发前先问了
     * `availableCaptureRequestKeys`；不问的话，部分 HAL 会让整条 capture 请求失败，
     * 表现是"按快门没反应"。
     */
    private val keyNameMethod by lazy {
        runCatching { CaptureRequest.Key::class.java.getMethod("getName") }.getOrNull()
    }

    fun requestKeyDeclared(ch: CameraCharacteristics, name: String): Boolean = runCatching {
        val m = keyNameMethod ?: return@runCatching false
        val list = ch.availableCaptureRequestKeys ?: return@runCatching false
        list.any { k -> runCatching { m.invoke(k) as? String }.getOrNull() == name }
    }.getOrDefault(false)

    /**
     * 这台机器上**可能存在**的私有开关。
     *
     * 两类判断分开：
     *  · 会话级（[Tweak.session]）：编译期拿不到 `availableSessionKeys` 的 key 名，
     *    只能按平台判断 —— ISZ 是 CAF/QCOM 的东西，非高通机器上一定没有；
     *  · 请求级：试着用 `characteristics.get()` 读一次，读得出来才算存在。
     *
     * 宁可少列也不乱列：硬下发一个不存在的 key，部分 HAL 会让整条 capture 请求失败，
     * 表现是"按快门没反应"，比没有这个开关糟得多。
     */
    fun tweaks(ch: CameraCharacteristics): List<Tweak> {
        val out = ArrayList<Tweak>()
        fun add(t: Tweak) {
            // 请求级：先问 HAL 认不认（availableCaptureRequestKeys），问不到再试读一次值。
            // 会话级：编译期拿不到 availableSessionKeys，只能按平台判断。
            val known = if (t.session) isQualcomm
            else requestKeyDeclared(ch, t.key) || intValue(ch, t.key) != null
            if (known) out += t
        }
        when (kind) {
            Kind.XIAOMI, Kind.OPPO, Kind.ONEPLUS, Kind.REALME, Kind.VIVO, Kind.IQOO -> {
                // 高通平台的 ISZ（In-Sensor Zoom）：2× 时把传感器中央区域全像素读出再重采样，
                // 解析力比纯裁切高一倍。会话级参数。
                add(
                    Tweak(
                        "isz", "传感器内变焦",
                        "org.codeaurora.qcamera3.sessionParameters.EnableInsensorZoom",
                        session = true, value = 1,
                        hint = "2× 时用传感器中央区域全像素读出，比裁切更清晰",
                    )
                )
            }
            else -> Unit
        }
        if (kind == Kind.VIVO || kind == Kind.IQOO) {
            add(
                Tweak(
                    "vivo_mode", "强制传感器模式", "vivo.control.forceSensorMode",
                    value = 1, hint = "让 HAL 按指定 sensor mode 出图，高像素模式有时需要它",
                )
            )
        }
        if (kind == Kind.OPPO || kind == Kind.ONEPLUS || kind == Kind.REALME) {
            add(
                Tweak(
                    "oplus_mode", "工程相机模式", "com.oplus.engineercamera.agingtest.mode.select",
                    byte = true, value = 0,
                    hint = "OPPO/一加工程相机的 agingtest 模式选择，字节型；一般保持 0",
                )
            )
        }
        if (kind == Kind.SAMSUNG) {
            add(
                Tweak(
                    "mtk_bpp", "RAW 位深", "com.mediatek.control.capture.raw.bpp",
                    value = 14, hint = "MTK 平台 RAW 输出的位深（10/12/14）",
                )
            )
        }
        // 高通的 sensor mode：切到高像素读出模式（48MP/50MP 那一档）。会话级，
        // 只有平台是骁龙且这颗头确实声明过高像素流时才列。
        if (isQualcomm && highResSizes(ch).isNotEmpty()) {
            add(
                Tweak(
                    "sensor_mode", "高像素 sensor 模式",
                    "org.codeaurora.qcamera3.sensor_meta_data.current_mode",
                    session = true, value = 1,
                    hint = "让 sensor 切到全像素读出模式。个别机型切了之后取景会变慢，异常就关掉",
                )
            )
        }
        return out
    }

    /** 把开关写进请求。类型不对就跳过，不让它把整条请求带崩。 */
    fun apply(b: CaptureRequest.Builder, list: List<Tweak>, enabled: Set<String>) {
        for (t in list) {
            if (t.id !in enabled) continue
            runCatching {
                if (t.byte) {
                    @Suppress("UNCHECKED_CAST")
                    val k = CaptureRequest.Key(t.key, Byte::class.java) as CaptureRequest.Key<Byte>
                    b.set(k, t.value.toByte())
                } else {
                    @Suppress("UNCHECKED_CAST")
                    val k = CaptureRequest.Key(t.key, Int::class.java) as CaptureRequest.Key<Int>
                    b.set(k, t.value)
                }
            }.onFailure {
                Diagnostics.log("cam", "私有键 ${t.key} 下发失败：${it.javaClass.simpleName}")
            }
        }
    }
}
