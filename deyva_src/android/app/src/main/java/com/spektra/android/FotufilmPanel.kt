package com.spektra.android

import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spektralab.engine.FotuFilm
import kotlinx.coroutines.launch
import org.json.JSONObject

data class FotufilmCfg(
    val filmId: String = "portra400",
    val mediumId: String = "crystal-archive",
    val exposureEv: Float = 0.0f,
    val highlights: Float = 0.0f,
    val shadows: Float = 0.0f,
    val shadowDetail: Float = 0.0f,
    val highlightDetail: Float = 0.0f,
    val printCorrection: Float = 0.0f,
    val blackPoint: Float = 0.0f,
    val whitePoint: Float = 1.0f,
    val saturation: Float = 1.0f,
    val vibrance: Float = 0.0f,
    val warmth: Float = 0.0f,
    val tint: Float = 0.0f,
    val couplers: Float = 1.0f,
    val gradeLift: Float = 0.0f,
    val gradeGain: Float = 0.0f,
    val preflash: Float = 0.0f,
    val expiredYears: Float = 0.0f,
    val bleach: Float = 0.0f,
    val filmStrength: Float = 1.0f,
    val grain: Float = 1.0f,
    val grainSize: Float = 1.0f,
    val grainColour: Float = 1.0f,
    val grainSoft: Float = 1.0f,
    val grainR: Float = 1.0f,
    val grainG: Float = 1.0f,
    val grainB: Float = 1.0f,
    val mottle: Float = 0.0f,
    val halation: Float = 1.0f,
    val halationColour: Float = 0.0f,
    val couplerReach: Float = 1.0f,
    val couplerRG: Float = 1.0f,
    val couplerGB: Float = 1.0f,
    val couplerSelf: Float = 1.0f,
    val fringe: Float = 0.0f,
    val fringeRadius: Float = 100.0f,
    val printerLamp: Float = 3200.0f,
    val printerM: Float = 0.4f,
    val printerY: Float = 0.5f,
    val printerEv: Float = 0.0f,
    val printerR: Float = 25.0f,
    val printerG: Float = 25.0f,
    val printerB: Float = 25.0f,
    val printerPreflash: Float = 0.0f,
    val vTemp: Float = 0.0f,
    val vTint: Float = 0.0f,
    val vExp: Float = 0.0f,
    val vCon: Float = 0.0f,
    val vBri: Float = 0.0f,
    val vSat: Float = 0.0f,
    val vHi: Float = 0.0f,
    val vSh: Float = 0.0f,
    val vBlk: Float = 0.0f,
    val vWht: Float = 0.0f,
    val vVig: Float = 0.0f,
    val vSharp: Float = 0.0f,
    val vTex: Float = 0.0f,
    val pfFrames: Float = 1.0f,
    val pfMargin: Float = 3.0f,
    val pfFx: Float = 0.0f,
    val pfFy: Float = 0.0f,
    val rebateFog: Float = 0.0f,
    val rebateLeaks: Float = 0.0f,
    val rebateFrameNo: Float = 0.0f,
    val rebateFNum: Float = 0.0f,
    val rebateCamSeed: Float = 1.0f,
    val rebateFrameSeed: Float = 1.0f,
    val dateSize: Float = 1.0f,
    val dateEv: Float = 5.5f,
    val dateInsetX: Float = 3.0f,
    val dateInsetY: Float = 2.4f,
    val sptvAlpha: Float = 0.93f,
    val sptvScale: Float = 1.0f,
    val pushStops: Float = 0f,
    val localTone: Boolean = true,
    val filmGrain: Boolean = false,
    val condenser: Boolean = false,
    val printer: Boolean = false,
    val edgeText: Boolean = true,
    val rebateOn: Boolean = false,
    val dateOn: Boolean = false,
    val sptvOn: Boolean = false,
    val sptvBroadcast: Boolean = true,
    val sptvBug: Boolean = true,
    val sptvLive: Boolean = true,
    val sptvBar: Boolean = true,
    val printLight: String = "",
    val digitalRef: String = "",
    val printFrame: String = "none",
    val printFrameGate: String = "super35",
    val gradeEncoded: Boolean = false,
    val pfCamera: String = "panoramic",
    val gaugeMm: Float = 0f,
    val rebateFormat: String = "135",
    val rebateHoles: String = "white",
    val rebateCarrier: String = "none",
    val dateText: String = "",
    val dateInk: String = "amber",
    val datePlacement: String = "frame",
    val dateCorner: String = "br",
    val dateStyle: String = "lcd",
    val sptvPreset: String = "classic",
    val sptvStyle: String = "classic",
    val sptvWall: String = "standard",
    val sptvChannel: String = "13",
    val sptvSub: String = "新闻",
    val sptvLiveText: String = "直播",
    val sptvTime: String = "星期五  20:03",
    val sptvCat: String = "各地新貌·城市发展",
    val sptvHeadline: String = "文旅融合激发新活力 传统文化焕发新魅力",
    val sptvTicker: String = "今年以来，我国经济运行总体平稳，高质量发展扎实推进。",
    val sptvMore: String = "更多资讯，敬请关注",
    val sptvProgZh: String = "新闻联播",
    val sptvProgEn: String = "XINWEN LIANBO",
)

object FotufilmCatalog {
    private var stocks: List<FotuFilm.Stock> = emptyList()
    private var ready = false
    fun init(ctx: Context) { if (ready) return; stocks = runCatching { FotuFilm.readCatalog(ctx) }.getOrDefault(emptyList()); ready = true }
    fun films(): List<FotuFilm.Stock> = stocks
    fun film(id: String): FotuFilm.Stock? = stocks.firstOrNull { it.id == id } ?: stocks.firstOrNull { it.id == "portra400" } ?: stocks.firstOrNull()
    fun groups(): List<Pair<String, List<FotuFilm.Stock>>> {
        val byKind = stocks.groupBy {
            when { it.reflection -> "一次成像"; it.reversal -> "反转片"; it.monochrome -> "黑白"; else -> "彩色负片" }
        }
        return listOf("彩色负片", "反转片", "黑白", "一次成像").mapNotNull { k -> byKind[k]?.let { k to it } }
    }
}

fun FotufilmCfg.resetTab(tab: String): FotufilmCfg = when (tab) {
    "films" -> copy(filmId = "portra400")
    "media" -> copy(mediumId = "crystal-archive")
    "tone" -> copy(exposureEv = 0.0f, highlights = 0.0f, shadows = 0.0f, shadowDetail = 0.0f, highlightDetail = 0.0f, printCorrection = 0.0f, blackPoint = 0.0f, whitePoint = 1.0f, filmStrength = 1.0f, digitalRef = "")
    "colour" -> copy(saturation = 1.0f, vibrance = 0.0f, warmth = 0.0f, tint = 0.0f, couplers = 1.0f, gradeLift = 0.0f, gradeGain = 0.0f, gradeEncoded = false)
    "film" -> copy(pushStops = 0f, preflash = 0.0f, expiredYears = 0.0f, bleach = 0.0f, localTone = true)
    "grain" -> copy(grain = 1.0f, grainSize = 1.0f, filmGrain = false, grainColour = 1.0f, grainSoft = 1.0f, grainR = 1.0f, grainG = 1.0f, grainB = 1.0f, mottle = 0.0f)
    "halo" -> copy(halation = 1.0f, halationColour = 0.0f, couplerReach = 1.0f, couplerRG = 1.0f, couplerGB = 1.0f, couplerSelf = 1.0f)
    "lens" -> copy(fringe = 0.0f, fringeRadius = 100.0f, condenser = false)
    "paper" -> copy(printer = false, printerLamp = 3200.0f, printerM = 0.4f, printerY = 0.5f, printerEv = 0.0f, printerR = 25.0f, printerG = 25.0f, printerB = 25.0f, printerPreflash = 0.0f, printLight = "", digitalRef = "")
    "view" -> copy(vTemp = 0.0f, vTint = 0.0f, vExp = 0.0f, vCon = 0.0f, vBri = 0.0f, vSat = 0.0f, vHi = 0.0f, vSh = 0.0f, vBlk = 0.0f, vWht = 0.0f, vVig = 0.0f, vSharp = 0.0f, vTex = 0.0f)
    "frame" -> copy(printFrame = "none", printFrameGate = "super35", gaugeMm = 0f, pfCamera = "panoramic", pfFrames = 1.0f, pfMargin = 3.0f, pfFx = 0.0f, pfFy = 0.0f, edgeText = true, rebateOn = false, rebateFormat = "135", rebateHoles = "white", rebateCarrier = "none", rebateFog = 0.0f, rebateLeaks = 0.0f, rebateFrameNo = 0.0f, rebateFNum = 0.0f, rebateCamSeed = 1.0f, rebateFrameSeed = 1.0f, dateOn = false, dateText = "", dateInk = "amber", datePlacement = "frame", dateCorner = "br", dateStyle = "lcd", dateSize = 1.0f, dateEv = 5.5f, dateInsetX = 3.0f, dateInsetY = 2.4f)
    "sptv" -> copy(sptvOn = false, sptvPreset = "classic", sptvStyle = "classic", sptvWall = "standard", sptvAlpha = 0.93f, sptvScale = 1.0f, sptvBroadcast = true, sptvBug = true, sptvLive = true, sptvBar = true, sptvChannel = "13", sptvSub = "新闻", sptvLiveText = "直播", sptvTime = "星期五  20:03", sptvCat = "各地新貌·城市发展", sptvHeadline = "文旅融合激发新活力 传统文化焕发新魅力", sptvTicker = "今年以来，我国经济运行总体平稳，高质量发展扎实推进。", sptvMore = "更多资讯，敬请关注", sptvProgZh = "新闻联播", sptvProgEn = "XINWEN LIANBO")
    else -> this
}

private val FOTO_DEFAULT = FotufilmCfg()
fun FotufilmCfg.isDirty(key: String): Boolean = when (key) {
    "exposureEv" -> exposureEv != FOTO_DEFAULT.exposureEv
    "highlights" -> highlights != FOTO_DEFAULT.highlights
    "shadows" -> shadows != FOTO_DEFAULT.shadows
    "shadowDetail" -> shadowDetail != FOTO_DEFAULT.shadowDetail
    "highlightDetail" -> highlightDetail != FOTO_DEFAULT.highlightDetail
    "printCorrection" -> printCorrection != FOTO_DEFAULT.printCorrection
    "blackPoint" -> blackPoint != FOTO_DEFAULT.blackPoint
    "whitePoint" -> whitePoint != FOTO_DEFAULT.whitePoint
    "saturation" -> saturation != FOTO_DEFAULT.saturation
    "vibrance" -> vibrance != FOTO_DEFAULT.vibrance
    "warmth" -> warmth != FOTO_DEFAULT.warmth
    "tint" -> tint != FOTO_DEFAULT.tint
    "couplers" -> couplers != FOTO_DEFAULT.couplers
    "gradeLift" -> gradeLift != FOTO_DEFAULT.gradeLift
    "gradeGain" -> gradeGain != FOTO_DEFAULT.gradeGain
    "preflash" -> preflash != FOTO_DEFAULT.preflash
    "expiredYears" -> expiredYears != FOTO_DEFAULT.expiredYears
    "bleach" -> bleach != FOTO_DEFAULT.bleach
    "filmStrength" -> filmStrength != FOTO_DEFAULT.filmStrength
    "grain" -> grain != FOTO_DEFAULT.grain
    "grainSize" -> grainSize != FOTO_DEFAULT.grainSize
    "grainColour" -> grainColour != FOTO_DEFAULT.grainColour
    "grainSoft" -> grainSoft != FOTO_DEFAULT.grainSoft
    "grainR" -> grainR != FOTO_DEFAULT.grainR
    "grainG" -> grainG != FOTO_DEFAULT.grainG
    "grainB" -> grainB != FOTO_DEFAULT.grainB
    "mottle" -> mottle != FOTO_DEFAULT.mottle
    "halation" -> halation != FOTO_DEFAULT.halation
    "halationColour" -> halationColour != FOTO_DEFAULT.halationColour
    "couplerReach" -> couplerReach != FOTO_DEFAULT.couplerReach
    "couplerRG" -> couplerRG != FOTO_DEFAULT.couplerRG
    "couplerGB" -> couplerGB != FOTO_DEFAULT.couplerGB
    "couplerSelf" -> couplerSelf != FOTO_DEFAULT.couplerSelf
    "fringe" -> fringe != FOTO_DEFAULT.fringe
    "fringeRadius" -> fringeRadius != FOTO_DEFAULT.fringeRadius
    "printerLamp" -> printerLamp != FOTO_DEFAULT.printerLamp
    "printerM" -> printerM != FOTO_DEFAULT.printerM
    "printerY" -> printerY != FOTO_DEFAULT.printerY
    "printerEv" -> printerEv != FOTO_DEFAULT.printerEv
    "printerR" -> printerR != FOTO_DEFAULT.printerR
    "printerG" -> printerG != FOTO_DEFAULT.printerG
    "printerB" -> printerB != FOTO_DEFAULT.printerB
    "printerPreflash" -> printerPreflash != FOTO_DEFAULT.printerPreflash
    "vTemp" -> vTemp != FOTO_DEFAULT.vTemp
    "vTint" -> vTint != FOTO_DEFAULT.vTint
    "vExp" -> vExp != FOTO_DEFAULT.vExp
    "vCon" -> vCon != FOTO_DEFAULT.vCon
    "vBri" -> vBri != FOTO_DEFAULT.vBri
    "vSat" -> vSat != FOTO_DEFAULT.vSat
    "vHi" -> vHi != FOTO_DEFAULT.vHi
    "vSh" -> vSh != FOTO_DEFAULT.vSh
    "vBlk" -> vBlk != FOTO_DEFAULT.vBlk
    "vWht" -> vWht != FOTO_DEFAULT.vWht
    "vVig" -> vVig != FOTO_DEFAULT.vVig
    "vSharp" -> vSharp != FOTO_DEFAULT.vSharp
    "vTex" -> vTex != FOTO_DEFAULT.vTex
    "pfFrames" -> pfFrames != FOTO_DEFAULT.pfFrames
    "pfMargin" -> pfMargin != FOTO_DEFAULT.pfMargin
    "pfFx" -> pfFx != FOTO_DEFAULT.pfFx
    "pfFy" -> pfFy != FOTO_DEFAULT.pfFy
    "rebateFog" -> rebateFog != FOTO_DEFAULT.rebateFog
    "rebateLeaks" -> rebateLeaks != FOTO_DEFAULT.rebateLeaks
    "rebateFrameNo" -> rebateFrameNo != FOTO_DEFAULT.rebateFrameNo
    "rebateFNum" -> rebateFNum != FOTO_DEFAULT.rebateFNum
    "rebateCamSeed" -> rebateCamSeed != FOTO_DEFAULT.rebateCamSeed
    "rebateFrameSeed" -> rebateFrameSeed != FOTO_DEFAULT.rebateFrameSeed
    "dateSize" -> dateSize != FOTO_DEFAULT.dateSize
    "dateEv" -> dateEv != FOTO_DEFAULT.dateEv
    "dateInsetX" -> dateInsetX != FOTO_DEFAULT.dateInsetX
    "dateInsetY" -> dateInsetY != FOTO_DEFAULT.dateInsetY
    "sptvAlpha" -> sptvAlpha != FOTO_DEFAULT.sptvAlpha
    "sptvScale" -> sptvScale != FOTO_DEFAULT.sptvScale
    "pushStops" -> pushStops != FOTO_DEFAULT.pushStops
    "localTone" -> localTone != FOTO_DEFAULT.localTone
    "filmGrain" -> filmGrain != FOTO_DEFAULT.filmGrain
    "condenser" -> condenser != FOTO_DEFAULT.condenser
    "printer" -> printer != FOTO_DEFAULT.printer
    "edgeText" -> edgeText != FOTO_DEFAULT.edgeText
    "rebateOn" -> rebateOn != FOTO_DEFAULT.rebateOn
    "dateOn" -> dateOn != FOTO_DEFAULT.dateOn
    "sptvOn" -> sptvOn != FOTO_DEFAULT.sptvOn
    "sptvBroadcast" -> sptvBroadcast != FOTO_DEFAULT.sptvBroadcast
    "sptvBug" -> sptvBug != FOTO_DEFAULT.sptvBug
    "sptvLive" -> sptvLive != FOTO_DEFAULT.sptvLive
    "sptvBar" -> sptvBar != FOTO_DEFAULT.sptvBar
    "filmId" -> filmId != FOTO_DEFAULT.filmId
    "mediumId" -> mediumId != FOTO_DEFAULT.mediumId
    "printLight" -> printLight != FOTO_DEFAULT.printLight
    "digitalRef" -> digitalRef != FOTO_DEFAULT.digitalRef
    "printFrame" -> printFrame != FOTO_DEFAULT.printFrame
    "printFrameGate" -> printFrameGate != FOTO_DEFAULT.printFrameGate
    "gradeEncoded" -> gradeEncoded != FOTO_DEFAULT.gradeEncoded
    "pfCamera" -> pfCamera != FOTO_DEFAULT.pfCamera
    "gaugeMm" -> gaugeMm != FOTO_DEFAULT.gaugeMm
    "rebateFormat" -> rebateFormat != FOTO_DEFAULT.rebateFormat
    "rebateHoles" -> rebateHoles != FOTO_DEFAULT.rebateHoles
    "rebateCarrier" -> rebateCarrier != FOTO_DEFAULT.rebateCarrier
    "dateText" -> dateText != FOTO_DEFAULT.dateText
    "dateInk" -> dateInk != FOTO_DEFAULT.dateInk
    "datePlacement" -> datePlacement != FOTO_DEFAULT.datePlacement
    "dateCorner" -> dateCorner != FOTO_DEFAULT.dateCorner
    "dateStyle" -> dateStyle != FOTO_DEFAULT.dateStyle
    "sptvPreset" -> sptvPreset != FOTO_DEFAULT.sptvPreset
    "sptvStyle" -> sptvStyle != FOTO_DEFAULT.sptvStyle
    "sptvWall" -> sptvWall != FOTO_DEFAULT.sptvWall
    "sptvChannel" -> sptvChannel != FOTO_DEFAULT.sptvChannel
    "sptvSub" -> sptvSub != FOTO_DEFAULT.sptvSub
    "sptvLiveText" -> sptvLiveText != FOTO_DEFAULT.sptvLiveText
    "sptvTime" -> sptvTime != FOTO_DEFAULT.sptvTime
    "sptvCat" -> sptvCat != FOTO_DEFAULT.sptvCat
    "sptvHeadline" -> sptvHeadline != FOTO_DEFAULT.sptvHeadline
    "sptvTicker" -> sptvTicker != FOTO_DEFAULT.sptvTicker
    "sptvMore" -> sptvMore != FOTO_DEFAULT.sptvMore
    "sptvProgZh" -> sptvProgZh != FOTO_DEFAULT.sptvProgZh
    "sptvProgEn" -> sptvProgEn != FOTO_DEFAULT.sptvProgEn
    else -> false
}
fun FotufilmCfg.dirtyTabs(): Set<String> {
    val out = HashSet<String>()
    if (isDirty("filmId")) out.add("films")
    if (isDirty("mediumId")) out.add("media")
    if (isDirty("exposureEv") || isDirty("highlights") || isDirty("shadows") || isDirty("shadowDetail") || isDirty("highlightDetail") || isDirty("printCorrection") || isDirty("blackPoint") || isDirty("whitePoint") || isDirty("filmStrength") || isDirty("digitalRef")) out.add("tone")
    if (isDirty("saturation") || isDirty("vibrance") || isDirty("warmth") || isDirty("tint") || isDirty("couplers") || isDirty("gradeLift") || isDirty("gradeGain") || isDirty("gradeEncoded")) out.add("colour")
    if (isDirty("pushStops") || isDirty("preflash") || isDirty("expiredYears") || isDirty("bleach") || isDirty("localTone")) out.add("film")
    if (isDirty("grain") || isDirty("grainSize") || isDirty("filmGrain") || isDirty("grainColour") || isDirty("grainSoft") || isDirty("grainR") || isDirty("grainG") || isDirty("grainB") || isDirty("mottle")) out.add("grain")
    if (isDirty("halation") || isDirty("halationColour") || isDirty("couplerReach") || isDirty("couplerRG") || isDirty("couplerGB") || isDirty("couplerSelf")) out.add("halo")
    if (isDirty("fringe") || isDirty("fringeRadius") || isDirty("condenser")) out.add("lens")
    if (isDirty("printer") || isDirty("printerLamp") || isDirty("printerM") || isDirty("printerY") || isDirty("printerEv") || isDirty("printerR") || isDirty("printerG") || isDirty("printerB") || isDirty("printerPreflash") || isDirty("printLight") || isDirty("digitalRef")) out.add("paper")
    if (isDirty("vTemp") || isDirty("vTint") || isDirty("vExp") || isDirty("vCon") || isDirty("vBri") || isDirty("vSat") || isDirty("vHi") || isDirty("vSh") || isDirty("vBlk") || isDirty("vWht") || isDirty("vVig") || isDirty("vSharp") || isDirty("vTex")) out.add("view")
    if (isDirty("printFrame") || isDirty("printFrameGate") || isDirty("gaugeMm") || isDirty("pfCamera") || isDirty("pfFrames") || isDirty("pfMargin") || isDirty("pfFx") || isDirty("pfFy") || isDirty("edgeText") || isDirty("rebateOn") || isDirty("rebateFormat") || isDirty("rebateHoles") || isDirty("rebateCarrier") || isDirty("rebateFog") || isDirty("rebateLeaks") || isDirty("rebateFrameNo") || isDirty("rebateFNum") || isDirty("rebateCamSeed") || isDirty("rebateFrameSeed") || isDirty("dateOn") || isDirty("dateText") || isDirty("dateInk") || isDirty("datePlacement") || isDirty("dateCorner") || isDirty("dateStyle") || isDirty("dateSize") || isDirty("dateEv") || isDirty("dateInsetX") || isDirty("dateInsetY")) out.add("frame")
    if (isDirty("sptvOn") || isDirty("sptvPreset") || isDirty("sptvStyle") || isDirty("sptvWall") || isDirty("sptvAlpha") || isDirty("sptvScale") || isDirty("sptvBroadcast") || isDirty("sptvBug") || isDirty("sptvLive") || isDirty("sptvBar") || isDirty("sptvChannel") || isDirty("sptvSub") || isDirty("sptvLiveText") || isDirty("sptvTime") || isDirty("sptvCat") || isDirty("sptvHeadline") || isDirty("sptvTicker") || isDirty("sptvMore") || isDirty("sptvProgZh") || isDirty("sptvProgEn")) out.add("sptv")
    return out
}

@Composable
fun FotufilmPanel(
    cfg: FotufilmCfg,
    onCfg: (FotufilmCfg) -> Unit,
    available: Boolean,
    unavailableReason: String?,
    reduceMotion: Boolean,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    onCommit: () -> Unit = {},
    modifier: Modifier = Modifier,
    scrollState: androidx.compose.foundation.ScrollState = rememberScrollState(),
) {
    var tab by rememberSaveable { mutableStateOf("films") }
    var group by rememberSaveable { mutableIntStateOf(FP_GROUP_OF[tab] ?: 0) }
    // tab 被别处改变（撤销/恢复/搜索跳转）时，主分类跟着走，不脱节。
    LaunchedEffect(tab) { group = FP_GROUP_OF[tab] ?: group }
    val subTabs = FP_GROUPS[group].second
    val stock = FotufilmCatalog.film(cfg.filmId)
    val mediums = remember(cfg.filmId) { FotufilmEngine.mediaFor(cfg.filmId) }
    val dirtyTabs = remember(cfg) { cfg.dirtyTabs() }
    val setCfg: (FotufilmCfg) -> Unit = { onCfg(it); onCommit() }
    var tip by remember { mutableStateOf<String?>(null) }
    var tipUndo by remember { mutableStateOf(false) }
    var tipGo by remember { mutableStateOf(false) }
    var flashGate by remember { mutableStateOf("") }
    LaunchedEffect(tip) { if (tip != null) { kotlinx.coroutines.delay(3000); tip = null; tipUndo = false; tipGo = false } }
    fun note(text: String, withUndo: Boolean = false, goSetting: Boolean = false) {
        tip = text; tipUndo = withUndo; tipGo = goSetting
    }
    val sectionOpen = remember { mutableStateMapOf<String, Boolean>() }
    val scrollSaver = Saver<MutableMap<String, ScrollState>, Map<String, Int>>(
        save = { m -> m.mapValues { it.value.value } },
        restore = { m -> m.mapValues { (_, v) -> ScrollState((v as? Number)?.toInt() ?: 0) }.toMutableMap() },
    )
    val tabScrolls = rememberSaveable(saver = scrollSaver) { mutableMapOf<String, ScrollState>() }
    val tabScroll = tabScrolls.getOrPut(tab) { ScrollState(0) }
    val filmListState = rememberLazyListState()
    val tabBarScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val tabLabel = when (tab) { "films" -> "胶片"; "media" -> "介质"; "tone" -> "影调"; "colour" -> "色彩"; "view" -> "观看"; "film" -> "冲洗"; "grain" -> "颗粒"; "halo" -> "光晕"; "lens" -> "镜头"; "paper" -> "相纸"; "frame" -> "边框"; "sptv" -> "水印"; else -> "" }
    Column(modifier.fillMaxWidth().fillMaxHeight()) {
        Row(
            Modifier.fillMaxWidth().padding(start = Fp.gutter, end = Fp.gutter, top = 12.dp, bottom = 12.dp)
                .glass(radius = Fp.rMd, fill = if (DvTheme.night.value) Dv.glassRegular else Dv.Surface.sunken, rimTop = 0.42f, topHaze = if (DvTheme.night.value) 0.16f else 0.05f)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(FotufilmEngine.mediumLabel(cfg.mediumId) + (stock?.kindMark()?.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "") + " · " + (if (available) "FotoFilm" else "未安装"), color = Dv.label3, fontSize = Fp.micro.sp)
            }
            DvHistButton("撤销", canUndo) { onUndo() }
            DvHistButton("重做", canRedo, mirror = true) { onRedo() }
        }
        Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "已进入${tabLabel}页" })
        Row(Modifier.fillMaxWidth().height(Fp.tabH).padding(horizontal = Fp.gutter)) {
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(Fp.rSm))
                    .background(if (group == 0) Dv.panelRaised else Color.Transparent)
                    .semantics { contentDescription = "打开胶片分类" }
                    .iosTap(pressDim = 0.72f) {
                        group = 0
                        if (tab !in listOf("films", "media")) tab = "films"
                    },
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("胶片", color = if (group == 0) Fp.accentText else Dv.label3,
                        fontFamily = if (group == 0) Dv.nameSerif else FontFamily.Default,
                        fontSize = Fp.label.sp,
                        fontWeight = if (group == 0) FontWeight.SemiBold else FontWeight.Normal)
                    if (group != 0 && ("films" in dirtyTabs || "media" in dirtyTabs)) {
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                    }
                }
            }
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(Fp.rSm))
                    .background(if (group == 1) Dv.panelRaised else Color.Transparent)
                    .semantics { contentDescription = "打开调色分类" }
                    .iosTap(pressDim = 0.72f) {
                        group = 1
                        if (tab !in listOf("tone", "colour", "view")) tab = "tone"
                    },
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("调色", color = if (group == 1) Fp.accentText else Dv.label3,
                        fontFamily = if (group == 1) Dv.nameSerif else FontFamily.Default,
                        fontSize = Fp.label.sp,
                        fontWeight = if (group == 1) FontWeight.SemiBold else FontWeight.Normal)
                    if (group != 1 && ("tone" in dirtyTabs || "colour" in dirtyTabs || "view" in dirtyTabs)) {
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                    }
                }
            }
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(Fp.rSm))
                    .background(if (group == 2) Dv.panelRaised else Color.Transparent)
                    .semantics { contentDescription = "打开冲洗分类" }
                    .iosTap(pressDim = 0.72f) {
                        group = 2
                        if (tab !in listOf("film", "grain", "halo", "lens")) tab = "film"
                    },
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("冲洗", color = if (group == 2) Fp.accentText else Dv.label3,
                        fontFamily = if (group == 2) Dv.nameSerif else FontFamily.Default,
                        fontSize = Fp.label.sp,
                        fontWeight = if (group == 2) FontWeight.SemiBold else FontWeight.Normal)
                    if (group != 2 && ("film" in dirtyTabs || "grain" in dirtyTabs || "halo" in dirtyTabs || "lens" in dirtyTabs)) {
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                    }
                }
            }
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(Fp.rSm))
                    .background(if (group == 3) Dv.panelRaised else Color.Transparent)
                    .semantics { contentDescription = "打开出片分类" }
                    .iosTap(pressDim = 0.72f) {
                        group = 3
                        if (tab !in listOf("paper", "frame", "sptv")) tab = "paper"
                    },
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("出片", color = if (group == 3) Fp.accentText else Dv.label3,
                        fontFamily = if (group == 3) Dv.nameSerif else FontFamily.Default,
                        fontSize = Fp.label.sp,
                        fontWeight = if (group == 3) FontWeight.SemiBold else FontWeight.Normal)
                    if (group != 3 && ("paper" in dirtyTabs || "frame" in dirtyTabs || "sptv" in dirtyTabs)) {
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(36.dp).padding(horizontal = Fp.gutter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (tab == "films" || subTabs.any { it.first == "films" }) {
                Column(
                    Modifier.height(36.dp).clip(RoundedCornerShape(Fp.rSm))
                        .semantics { contentDescription = "打开胶片页" }
                        .iosTap(pressDim = 0.72f) { tab = "films" }
                    , horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("胶片", color = if (tab == "films") Fp.accentText else Dv.label3,
                            fontSize = Fp.micro.sp,
                            fontWeight = if (tab == "films") FontWeight.SemiBold else FontWeight.Normal)
                        if (tab != "films" && "films" in dirtyTabs) {
                            Spacer(Modifier.width(3.dp))
                            Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.width(18.dp).height(2.dp).background(if (tab == "films") Dv.accent else Color.Transparent))
                }
            }
            if (tab == "media" || subTabs.any { it.first == "media" }) {
                Column(
                    Modifier.height(36.dp).clip(RoundedCornerShape(Fp.rSm))
                        .semantics { contentDescription = "打开介质页" }
                        .iosTap(pressDim = 0.72f) { tab = "media" }
                    , horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("介质", color = if (tab == "media") Fp.accentText else Dv.label3,
                            fontSize = Fp.micro.sp,
                            fontWeight = if (tab == "media") FontWeight.SemiBold else FontWeight.Normal)
                        if (tab != "media" && "media" in dirtyTabs) {
                            Spacer(Modifier.width(3.dp))
                            Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.width(18.dp).height(2.dp).background(if (tab == "media") Dv.accent else Color.Transparent))
                }
            }
            if (tab == "tone" || subTabs.any { it.first == "tone" }) {
                Column(
                    Modifier.height(36.dp).clip(RoundedCornerShape(Fp.rSm))
                        .semantics { contentDescription = "打开影调页" }
                        .iosTap(pressDim = 0.72f) { tab = "tone" }
                    , horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("影调", color = if (tab == "tone") Fp.accentText else Dv.label3,
                            fontSize = Fp.micro.sp,
                            fontWeight = if (tab == "tone") FontWeight.SemiBold else FontWeight.Normal)
                        if (tab != "tone" && "tone" in dirtyTabs) {
                            Spacer(Modifier.width(3.dp))
                            Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.width(18.dp).height(2.dp).background(if (tab == "tone") Dv.accent else Color.Transparent))
                }
            }
            if (tab == "colour" || subTabs.any { it.first == "colour" }) {
                Column(
                    Modifier.height(36.dp).clip(RoundedCornerShape(Fp.rSm))
                        .semantics { contentDescription = "打开色彩页" }
                        .iosTap(pressDim = 0.72f) { tab = "colour" }
                    , horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("色彩", color = if (tab == "colour") Fp.accentText else Dv.label3,
                            fontSize = Fp.micro.sp,
                            fontWeight = if (tab == "colour") FontWeight.SemiBold else FontWeight.Normal)
                        if (tab != "colour" && "colour" in dirtyTabs) {
                            Spacer(Modifier.width(3.dp))
                            Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.width(18.dp).height(2.dp).background(if (tab == "colour") Dv.accent else Color.Transparent))
                }
            }
            if (tab == "view" || subTabs.any { it.first == "view" }) {
                Column(
                    Modifier.height(36.dp).clip(RoundedCornerShape(Fp.rSm))
                        .semantics { contentDescription = "打开观看页" }
                        .iosTap(pressDim = 0.72f) { tab = "view" }
                    , horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("观看", color = if (tab == "view") Fp.accentText else Dv.label3,
                            fontSize = Fp.micro.sp,
                            fontWeight = if (tab == "view") FontWeight.SemiBold else FontWeight.Normal)
                        if (tab != "view" && "view" in dirtyTabs) {
                            Spacer(Modifier.width(3.dp))
                            Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.width(18.dp).height(2.dp).background(if (tab == "view") Dv.accent else Color.Transparent))
                }
            }
            if (tab == "film" || subTabs.any { it.first == "film" }) {
                Column(
                    Modifier.height(36.dp).clip(RoundedCornerShape(Fp.rSm))
                        .semantics { contentDescription = "打开冲洗页" }
                        .iosTap(pressDim = 0.72f) { tab = "film" }
                    , horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("冲洗", color = if (tab == "film") Fp.accentText else Dv.label3,
                            fontSize = Fp.micro.sp,
                            fontWeight = if (tab == "film") FontWeight.SemiBold else FontWeight.Normal)
                        if (tab != "film" && "film" in dirtyTabs) {
                            Spacer(Modifier.width(3.dp))
                            Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.width(18.dp).height(2.dp).background(if (tab == "film") Dv.accent else Color.Transparent))
                }
            }
            if (tab == "grain" || subTabs.any { it.first == "grain" }) {
                Column(
                    Modifier.height(36.dp).clip(RoundedCornerShape(Fp.rSm))
                        .semantics { contentDescription = "打开颗粒页" }
                        .iosTap(pressDim = 0.72f) { tab = "grain" }
                    , horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("颗粒", color = if (tab == "grain") Fp.accentText else Dv.label3,
                            fontSize = Fp.micro.sp,
                            fontWeight = if (tab == "grain") FontWeight.SemiBold else FontWeight.Normal)
                        if (tab != "grain" && "grain" in dirtyTabs) {
                            Spacer(Modifier.width(3.dp))
                            Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.width(18.dp).height(2.dp).background(if (tab == "grain") Dv.accent else Color.Transparent))
                }
            }
            if (tab == "halo" || subTabs.any { it.first == "halo" }) {
                Column(
                    Modifier.height(36.dp).clip(RoundedCornerShape(Fp.rSm))
                        .semantics { contentDescription = "打开光晕页" }
                        .iosTap(pressDim = 0.72f) { tab = "halo" }
                    , horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("光晕", color = if (tab == "halo") Fp.accentText else Dv.label3,
                            fontSize = Fp.micro.sp,
                            fontWeight = if (tab == "halo") FontWeight.SemiBold else FontWeight.Normal)
                        if (tab != "halo" && "halo" in dirtyTabs) {
                            Spacer(Modifier.width(3.dp))
                            Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.width(18.dp).height(2.dp).background(if (tab == "halo") Dv.accent else Color.Transparent))
                }
            }
            if (tab == "lens" || subTabs.any { it.first == "lens" }) {
                Column(
                    Modifier.height(36.dp).clip(RoundedCornerShape(Fp.rSm))
                        .semantics { contentDescription = "打开镜头页" }
                        .iosTap(pressDim = 0.72f) { tab = "lens" }
                    , horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("镜头", color = if (tab == "lens") Fp.accentText else Dv.label3,
                            fontSize = Fp.micro.sp,
                            fontWeight = if (tab == "lens") FontWeight.SemiBold else FontWeight.Normal)
                        if (tab != "lens" && "lens" in dirtyTabs) {
                            Spacer(Modifier.width(3.dp))
                            Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.width(18.dp).height(2.dp).background(if (tab == "lens") Dv.accent else Color.Transparent))
                }
            }
            if (tab == "paper" || subTabs.any { it.first == "paper" }) {
                Column(
                    Modifier.height(36.dp).clip(RoundedCornerShape(Fp.rSm))
                        .semantics { contentDescription = "打开相纸页" }
                        .iosTap(pressDim = 0.72f) { tab = "paper" }
                    , horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("相纸", color = if (tab == "paper") Fp.accentText else Dv.label3,
                            fontSize = Fp.micro.sp,
                            fontWeight = if (tab == "paper") FontWeight.SemiBold else FontWeight.Normal)
                        if (tab != "paper" && "paper" in dirtyTabs) {
                            Spacer(Modifier.width(3.dp))
                            Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.width(18.dp).height(2.dp).background(if (tab == "paper") Dv.accent else Color.Transparent))
                }
            }
            if (tab == "frame" || subTabs.any { it.first == "frame" }) {
                Column(
                    Modifier.height(36.dp).clip(RoundedCornerShape(Fp.rSm))
                        .semantics { contentDescription = "打开边框页" }
                        .iosTap(pressDim = 0.72f) { tab = "frame" }
                    , horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("边框", color = if (tab == "frame") Fp.accentText else Dv.label3,
                            fontSize = Fp.micro.sp,
                            fontWeight = if (tab == "frame") FontWeight.SemiBold else FontWeight.Normal)
                        if (tab != "frame" && "frame" in dirtyTabs) {
                            Spacer(Modifier.width(3.dp))
                            Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.width(18.dp).height(2.dp).background(if (tab == "frame") Dv.accent else Color.Transparent))
                }
            }
            if (tab == "sptv" || subTabs.any { it.first == "sptv" }) {
                Column(
                    Modifier.height(36.dp).clip(RoundedCornerShape(Fp.rSm))
                        .semantics { contentDescription = "打开水印页" }
                        .iosTap(pressDim = 0.72f) { tab = "sptv" }
                    , horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("水印", color = if (tab == "sptv") Fp.accentText else Dv.label3,
                            fontSize = Fp.micro.sp,
                            fontWeight = if (tab == "sptv") FontWeight.SemiBold else FontWeight.Normal)
                        if (tab != "sptv" && "sptv" in dirtyTabs) {
                            Spacer(Modifier.width(3.dp))
                            Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accent))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.width(18.dp).height(2.dp).background(if (tab == "sptv") Dv.accent else Color.Transparent))
                }
            }
        }
        if (!available) {
            Text(unavailableReason ?: "FotoFilm 引擎未安装。", color = Dv.label3, fontSize = Fp.micro.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 8.dp))
        }
        if (tab != "films" && tab != "media") {
            val note = when (tab) {
                "tone" -> "高光/阴影是曲线两端；细调在印相层。"
                "colour" -> "1 是原样；层间抑制是乳剂串扰。"
                "film" -> "推拉与预闪发生在显影前后。"
                "grain" -> "开「真胶片颗粒」后三层分量才生效。"
                "halo" -> "光晕在片基回弹；扩散决定层间影响。"
                "lens" -> "色边在镜头端；聚光/漫射选放大机。"
                "paper" -> "开印片机后灯温与滤镜才生效。"
                "view" -> "观看级调整，不改底片密度。"
                "frame" -> "印刷边框与片边二选一，只生效一层。"
                "sptv" -> "广电新闻水印整层叠在成片上。"
                else -> ""
            }
            Text(note, color = Dv.label3, fontSize = Fp.micro.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 10.dp))
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (tab) {
                "films" -> FilmsPane(cfg, setCfg, filmListState)
                "media" -> Column(Modifier.fillMaxWidth().verticalScroll(tabScroll)) {
                    FotufilmEngine.mediumGroups(mediums).forEach { (groupName, groupNote, items) ->
                        MediumGroup(groupName, groupNote, items, cfg.mediumId) { m -> setCfg(cfg.copy(mediumId = m)) }
                    }
                    Text("介质决定印相/扫描那一步：相纸是投影印相，电影印片是拷贝印制，Ilfochrome 是银盐直印；「数字参考」「负片」「Cineon Log」不印纸。换卷时会回到这支卷的默认介质。",
                        color = Dv.label3, fontSize = Fp.micro.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 10.dp))
                }
                else -> Column(Modifier.fillMaxWidth().verticalScroll(tabScroll)) {
            if (tab == "tone") {
                        SectionLabel("胶片强度", 1)
                        FpParamBlock("胶片强度", "%.2f".format(cfg.filmStrength), note="1 = 纯胶片，0 = 原片", dirty = cfg.isDirty("filmStrength")) {
                            TickerSlider(cfg.filmStrength, { setCfg(cfg.copy(filmStrength = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                        }
                        if (cfg.mediumId == "screen") {
                            FpChoiceGroup("数字参考风格", listOf("" to "自动色阶", "graded-print" to "分级印相", "reference-exposure" to "参考曝光"), cfg.digitalRef) { setCfg(cfg.copy(digitalRef = it)) }
                        }
                        SectionLabel("曲线", 3)
                        FpParamBlock("曝光", "%+.2f 档".format(cfg.exposureEv), note="底片受光量", dirty = cfg.isDirty("exposureEv")) {
                            TickerSlider(cfg.exposureEv, { setCfg(cfg.copy(exposureEv = it)) }, onCommit, -2.0f..2.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("高光", "%+.2f".format(cfg.highlights), note="往右收高光", dirty = cfg.isDirty("highlights")) {
                            TickerSlider(cfg.highlights, { setCfg(cfg.copy(highlights = it)) }, onCommit, -1.0f..1.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("阴影", "%+.2f".format(cfg.shadows), note="往右提阴影", dirty = cfg.isDirty("shadows")) {
                            TickerSlider(cfg.shadows, { setCfg(cfg.copy(shadows = it)) }, onCommit, -1.0f..1.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                        }
                        if (cfg.mediumId == "screen") {
                            FpChoiceGroup("数字参考风格", listOf("" to "自动色阶", "graded-print" to "分级印相", "reference-exposure" to "参考曝光"), cfg.digitalRef) { setCfg(cfg.copy(digitalRef = it)) }
                        }
                        val advOpen_sec2 = sectionOpen.getOrPut("tone|印相（相纸）") { false }
                        FpAdvSection("印相（相纸）", 5, advOpen_sec2, { sectionOpen["tone|印相（相纸）"] = !advOpen_sec2 }) {
                            FpParamBlock("提暗部", "%.2f".format(cfg.shadowDetail), note="仅数字参考介质", dirty = cfg.isDirty("shadowDetail")) {
                                TickerSlider(cfg.shadowDetail, { setCfg(cfg.copy(shadowDetail = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("收高光", "%.2f".format(cfg.highlightDetail), note="仅数字参考介质", dirty = cfg.isDirty("highlightDetail")) {
                                TickerSlider(cfg.highlightDetail, { setCfg(cfg.copy(highlightDetail = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("印相校正", "%.2f".format(cfg.printCorrection), note="往右把偏色收到中性", dirty = cfg.isDirty("printCorrection")) {
                                TickerSlider(cfg.printCorrection, { setCfg(cfg.copy(printCorrection = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("黑点", "%.2f".format(cfg.blackPoint), note="把黑抬成灰", dirty = cfg.isDirty("blackPoint")) {
                                TickerSlider(cfg.blackPoint, { setCfg(cfg.copy(blackPoint = it)) }, onCommit, 0.0f..0.5f, 0.01f, 0.1f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("白点", "%.2f".format(cfg.whitePoint), note="压白留高光", dirty = cfg.isDirty("whitePoint")) {
                                TickerSlider(cfg.whitePoint, { setCfg(cfg.copy(whitePoint = it)) }, onCommit, 0.5f..1.0f, 0.01f, 0.1f, reduceMotion, 1.0f)
                            }
                            if (cfg.mediumId == "screen") {
                                FpChoiceGroup("数字参考风格", listOf("" to "自动色阶", "graded-print" to "分级印相", "reference-exposure" to "参考曝光"), cfg.digitalRef) { setCfg(cfg.copy(digitalRef = it)) }
                            }
                        }
                }
            if (tab == "colour") {
                        SectionLabel("基础", 4)
                        FpParamBlock("饱和度", "%.2f".format(cfg.saturation), note="1 是原样", dirty = cfg.isDirty("saturation")) {
                            TickerSlider(cfg.saturation, { setCfg(cfg.copy(saturation = it)) }, onCommit, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                        }
                        FpParamBlock("鲜艳度", "%+.2f".format(cfg.vibrance), note="只动低饱和", dirty = cfg.isDirty("vibrance")) {
                            TickerSlider(cfg.vibrance, { setCfg(cfg.copy(vibrance = it)) }, onCommit, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("色温", "%+.2f".format(cfg.warmth), note="往右暖，往左冷", dirty = cfg.isDirty("warmth")) {
                            TickerSlider(cfg.warmth, { setCfg(cfg.copy(warmth = it)) }, onCommit, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("色调", "%+.2f".format(cfg.tint), note="往右品红，往左绿", dirty = cfg.isDirty("tint")) {
                            TickerSlider(cfg.tint, { setCfg(cfg.copy(tint = it)) }, onCommit, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                        }
                        FpChoiceGroup("分级作用域", listOf("light" to "线性光", "encoded" to "编码信号"), if (cfg.gradeEncoded) "encoded" else "light") { setCfg(cfg.copy(gradeEncoded = it == "encoded")) }
                        val advOpen_sec1 = sectionOpen.getOrPut("colour|乳剂") { false }
                        FpAdvSection("乳剂", 1, advOpen_sec1, { sectionOpen["colour|乳剂"] = !advOpen_sec1 }) {
                            FpParamBlock("层间抑制", "%.2f".format(cfg.couplers), note="乳剂层串扰", dirty = cfg.isDirty("couplers")) {
                                TickerSlider(cfg.couplers, { setCfg(cfg.copy(couplers = it)) }, onCommit, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                            }
                            FpChoiceGroup("分级作用域", listOf("light" to "线性光", "encoded" to "编码信号"), if (cfg.gradeEncoded) "encoded" else "light") { setCfg(cfg.copy(gradeEncoded = it == "encoded")) }
                        }
                        val advOpen_sec2 = sectionOpen.getOrPut("colour|分级") { false }
                        FpAdvSection("分级", 2, advOpen_sec2, { sectionOpen["colour|分级"] = !advOpen_sec2 }) {
                            FpParamBlock("分级 · 提升", "%+.2f".format(cfg.gradeLift), note="暗部染色", dirty = cfg.isDirty("gradeLift")) {
                                TickerSlider(cfg.gradeLift, { setCfg(cfg.copy(gradeLift = it)) }, onCommit, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("分级 · 增益", "%+.2f".format(cfg.gradeGain), note="高光染色", dirty = cfg.isDirty("gradeGain")) {
                                TickerSlider(cfg.gradeGain, { setCfg(cfg.copy(gradeGain = it)) }, onCommit, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                            }
                            FpChoiceGroup("分级作用域", listOf("light" to "线性光", "encoded" to "编码信号"), if (cfg.gradeEncoded) "encoded" else "light") { setCfg(cfg.copy(gradeEncoded = it == "encoded")) }
                        }
                }
            if (tab == "film") {
                        SectionLabel("推拉显影", 3)
                        val fctx = androidx.compose.ui.platform.LocalContext.current
                        val pushOpts = remember(cfg.filmId) {
                            val l = ArrayList<Pair<String, String>>()
                            l.add("0" to "不推拉")
                            FotufilmEngine.pushStops(fctx, cfg.filmId).forEach { v ->
                                if (kotlin.math.abs(v) > 1e-4f) {
                                    val s = String.format(java.util.Locale.US, "%.4g", v)
                                    val lbl = (if (kotlin.math.abs(v - kotlin.math.round(v)) < 1e-4f) String.format(java.util.Locale.US, "%+.0f", v) else String.format(java.util.Locale.US, "%+.1f", v)) + " 档"
                                    l.add(s to lbl)
                                }
                            }
                            l
                        }
                        val pushCur = pushOpts.firstOrNull { kotlin.math.abs(it.first.toFloat() - cfg.pushStops) < 1e-3f }?.first ?: "0"
                        FpChoiceGroup("推拉", pushOpts, pushCur) { setCfg(cfg.copy(pushStops = it.toFloat())) }
                        SectionLabel("时间与老化", 3)
                        FpParamBlock("相机预闪", "%.3f".format(cfg.preflash), note="预闪抬暗部", dirty = cfg.isDirty("preflash")) {
                            TickerSlider(cfg.preflash, { setCfg(cfg.copy(preflash = it)) }, onCommit, 0.0f..0.25f, 0.005f, 0.05f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("过期", "%.0f 年".format(cfg.expiredYears), note="速度损失加灰雾", dirty = cfg.isDirty("expiredYears")) {
                            TickerSlider(cfg.expiredYears, { setCfg(cfg.copy(expiredYears = it)) }, onCommit, 0.0f..20.0f, 1.0f, 5.0f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("漂白", "%.2f".format(cfg.bleach), note="留银提反差降色", dirty = cfg.isDirty("bleach")) {
                            TickerSlider(cfg.bleach, { setCfg(cfg.copy(bleach = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                        }
                        Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                            ToggleRow("目标色调", "按区域分配影调", cfg.localTone, { setCfg(cfg.copy(localTone = it)) })
                        }
                }
            if (tab == "grain") {
                        SectionLabel("总量", 2)
                        FpParamBlock("颗粒强度", "%.2f".format(cfg.grain), note="总量", dirty = cfg.isDirty("grain")) {
                            TickerSlider(cfg.grain, { setCfg(cfg.copy(grain = it)) }, onCommit, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                        }
                        FpParamBlock("颗粒大小", "%.2f".format(cfg.grainSize), note="团块粗细", dirty = cfg.isDirty("grainSize")) {
                            TickerSlider(cfg.grainSize, { setCfg(cfg.copy(grainSize = it)) }, onCommit, 0.5f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                        }
                        Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                            ToggleRow("真胶片颗粒", "开后三层分量生效", cfg.filmGrain, { setCfg(cfg.copy(filmGrain = it)) })
                        }
                        val depOpen_sec2 = sectionOpen.getOrPut("grain|真胶片颗粒（需开启）") { false }
                        FpDepSection("真胶片颗粒（需开启）", "真胶片颗粒", 5, cfg.filmGrain, depOpen_sec2, flashGate == "filmGrain",
                            onExpand = { sectionOpen["grain|真胶片颗粒（需开启）"] = !depOpen_sec2 },
                            onEnable = { setCfg(cfg.copy(filmGrain = true)); flashGate = "filmGrain"; sectionOpen["grain|真胶片颗粒（需开启）"] = true },
                            onDisabledTap = { note("「彩色颗粒」需要真胶片颗粒，先到本页顶部开启", goSetting = true) }
                        ) {
                            FpParamBlock("彩色颗粒", "%.2f".format(cfg.grainColour), note="需真胶片颗粒", dirty = cfg.isDirty("grainColour")) {
                                TickerSlider(cfg.grainColour, { setCfg(cfg.copy(grainColour = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                            }
                            FpParamBlock("扫描柔度", "%.2f".format(cfg.grainSoft), note="需真胶片颗粒", dirty = cfg.isDirty("grainSoft")) {
                                TickerSlider(cfg.grainSoft, { setCfg(cfg.copy(grainSoft = it)) }, onCommit, 0.5f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                            }
                            FpParamBlock("红层颗粒", "%.2f".format(cfg.grainR), note="需真胶片颗粒", dirty = cfg.isDirty("grainR")) {
                                TickerSlider(cfg.grainR, { setCfg(cfg.copy(grainR = it)) }, onCommit, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                            }
                            FpParamBlock("绿层颗粒", "%.2f".format(cfg.grainG), note="需真胶片颗粒", dirty = cfg.isDirty("grainG")) {
                                TickerSlider(cfg.grainG, { setCfg(cfg.copy(grainG = it)) }, onCommit, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                            }
                            FpParamBlock("蓝层颗粒", "%.2f".format(cfg.grainB), note="需真胶片颗粒", dirty = cfg.isDirty("grainB")) {
                                TickerSlider(cfg.grainB, { setCfg(cfg.copy(grainB = it)) }, onCommit, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                            }
                        }
                        SectionLabel("不匀", 1)
                        FpParamBlock("颗粒不匀", "%.2f".format(cfg.mottle), note="团簇起伏", dirty = cfg.isDirty("mottle")) {
                            TickerSlider(cfg.mottle, { setCfg(cfg.copy(mottle = it)) }, onCommit, 0.0f..0.9f, 0.02f, 0.25f, reduceMotion, 0.0f)
                        }
                }
            if (tab == "halo") {
                        SectionLabel("光晕", 2)
                        FpParamBlock("光晕", "%.2f".format(cfg.halation), note="片基内回弹", dirty = cfg.isDirty("halation")) {
                            TickerSlider(cfg.halation, { setCfg(cfg.copy(halation = it)) }, onCommit, 0.0f..4.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                        }
                        FpParamBlock("光晕颜色", "%.2f".format(cfg.halationColour), note="", dirty = cfg.isDirty("halationColour")) {
                            TickerSlider(cfg.halationColour, { setCfg(cfg.copy(halationColour = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                        }
                        SectionLabel("乳剂层扩散", 4)
                        FpParamBlock("层间扩散", "%.2f".format(cfg.couplerReach), note="", dirty = cfg.isDirty("couplerReach")) {
                            TickerSlider(cfg.couplerReach, { setCfg(cfg.copy(couplerReach = it)) }, onCommit, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                        }
                        FpParamBlock("红–绿扩散", "%.2f".format(cfg.couplerRG), note="", dirty = cfg.isDirty("couplerRG")) {
                            TickerSlider(cfg.couplerRG, { setCfg(cfg.copy(couplerRG = it)) }, onCommit, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                        }
                        FpParamBlock("绿–蓝扩散", "%.2f".format(cfg.couplerGB), note="", dirty = cfg.isDirty("couplerGB")) {
                            TickerSlider(cfg.couplerGB, { setCfg(cfg.copy(couplerGB = it)) }, onCommit, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                        }
                        FpParamBlock("边缘对比", "%.2f".format(cfg.couplerSelf), note="", dirty = cfg.isDirty("couplerSelf")) {
                            TickerSlider(cfg.couplerSelf, { setCfg(cfg.copy(couplerSelf = it)) }, onCommit, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                        }
                }
            if (tab == "lens") {
                        SectionLabel("镜头", 2)
                        FpParamBlock("色边", "%.2f".format(cfg.fringe), note="高反差边缘的色散", dirty = cfg.isDirty("fringe")) {
                            TickerSlider(cfg.fringe, { setCfg(cfg.copy(fringe = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("色边半径", "%.0f".format(cfg.fringeRadius), note="微米大于扩散", dirty = cfg.isDirty("fringeRadius")) {
                            TickerSlider(cfg.fringeRadius, { setCfg(cfg.copy(fringeRadius = it)) }, onCommit, 20.0f..300.0f, 5.0f, 20.0f, reduceMotion, 100.0f)
                        }
                        Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                            ToggleRow("聚光放大机", "聚光对比更硬", cfg.condenser, { setCfg(cfg.copy(condenser = it)) })
                        }
                }
            if (tab == "paper") {
                        Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                            ToggleRow("光学印片机", "开后灯温滤镜生效", cfg.printer, { setCfg(cfg.copy(printer = it)) })
                        }
                        val depOpen_sec1 = sectionOpen.getOrPut("paper|印片机") { false }
                        FpDepSection("印片机", "光学印片机", 7, cfg.printer, depOpen_sec1, flashGate == "printer",
                            onExpand = { sectionOpen["paper|印片机"] = !depOpen_sec1 },
                            onEnable = { setCfg(cfg.copy(printer = true)); flashGate = "printer"; sectionOpen["paper|印片机"] = true },
                            onDisabledTap = { note("「印片灯温」需要光学印片机，先到本页顶部开启", goSetting = true) }
                        ) {
                            FpParamBlock("印片灯温", "%.0f K".format(cfg.printerLamp), note="3200 是默认", dirty = cfg.isDirty("printerLamp")) {
                                TickerSlider(cfg.printerLamp, { setCfg(cfg.copy(printerLamp = it)) }, onCommit, 2800.0f..3600.0f, 10.0f, 100.0f, reduceMotion, 3200.0f)
                            }
                            FpParamBlock("洋红滤镜", "%.2f".format(cfg.printerM), note="加洋红让画面偏绿", dirty = cfg.isDirty("printerM")) {
                                TickerSlider(cfg.printerM, { setCfg(cfg.copy(printerM = it)) }, onCommit, 0.0f..1.2f, 0.02f, 0.1f, reduceMotion, 0.4f)
                            }
                            FpParamBlock("黄滤镜", "%.2f".format(cfg.printerY), note="加黄让画面偏蓝", dirty = cfg.isDirty("printerY")) {
                                TickerSlider(cfg.printerY, { setCfg(cfg.copy(printerY = it)) }, onCommit, 0.0f..1.2f, 0.02f, 0.1f, reduceMotion, 0.5f)
                            }
                            FpParamBlock("印片曝光", "%+.1f".format(cfg.printerEv), note="相纸整体曝光", dirty = cfg.isDirty("printerEv")) {
                                TickerSlider(cfg.printerEv, { setCfg(cfg.copy(printerEv = it)) }, onCommit, -6.0f..6.0f, 0.1f, 1.0f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("红光合", "%.0f".format(cfg.printerR), note="正片瞄准 25", dirty = cfg.isDirty("printerR")) {
                                TickerSlider(cfg.printerR, { setCfg(cfg.copy(printerR = it)) }, onCommit, 1.0f..50.0f, 1.0f, 5.0f, reduceMotion, 25.0f)
                            }
                            FpParamBlock("绿光合", "%.0f".format(cfg.printerG), note="", dirty = cfg.isDirty("printerG")) {
                                TickerSlider(cfg.printerG, { setCfg(cfg.copy(printerG = it)) }, onCommit, 1.0f..50.0f, 1.0f, 5.0f, reduceMotion, 25.0f)
                            }
                            FpParamBlock("蓝光合", "%.0f".format(cfg.printerB), note="", dirty = cfg.isDirty("printerB")) {
                                TickerSlider(cfg.printerB, { setCfg(cfg.copy(printerB = it)) }, onCommit, 1.0f..50.0f, 1.0f, 5.0f, reduceMotion, 25.0f)
                            }
                        }
                        SectionLabel("预闪", 1)
                        FpParamBlock("印片预闪", "%.3f".format(cfg.printerPreflash), note="整体预闪，抬暗部", dirty = cfg.isDirty("printerPreflash")) {
                            TickerSlider(cfg.printerPreflash, { setCfg(cfg.copy(printerPreflash = it)) }, onCommit, 0.0f..0.1f, 0.005f, 0.02f, reduceMotion, 0.0f)
                        }
                        val advOpen_sec3 = sectionOpen.getOrPut("paper|观察光源") { false }
                        FpAdvSection("观察光源", 3, advOpen_sec3, { sectionOpen["paper|观察光源"] = !advOpen_sec3 }) {
                            FpChoiceGroup("参考光源", listOf("" to "参考（D50）", "d65" to "日光", "tungsten" to "钨丝"), cfg.printLight) { setCfg(cfg.copy(printLight = it)) }
                        }
                }
            if (tab == "view") {
                        SectionLabel("白平衡", 2)
                        FpParamBlock("色温", "%+.0f".format(cfg.vTemp), note="", dirty = cfg.isDirty("vTemp")) {
                            TickerSlider(cfg.vTemp, { setCfg(cfg.copy(vTemp = it)) }, onCommit, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("色调", "%+.0f".format(cfg.vTint), note="", dirty = cfg.isDirty("vTint")) {
                            TickerSlider(cfg.vTint, { setCfg(cfg.copy(vTint = it)) }, onCommit, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                        }
                        SectionLabel("影调", 7)
                        FpParamBlock("曝光", "%+.2f".format(cfg.vExp), note="", dirty = cfg.isDirty("vExp")) {
                            TickerSlider(cfg.vExp, { setCfg(cfg.copy(vExp = it)) }, onCommit, -3.0f..3.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("对比度", "%+.0f".format(cfg.vCon), note="", dirty = cfg.isDirty("vCon")) {
                            TickerSlider(cfg.vCon, { setCfg(cfg.copy(vCon = it)) }, onCommit, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("亮度", "%+.0f".format(cfg.vBri), note="", dirty = cfg.isDirty("vBri")) {
                            TickerSlider(cfg.vBri, { setCfg(cfg.copy(vBri = it)) }, onCommit, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("高光", "%+.0f".format(cfg.vHi), note="", dirty = cfg.isDirty("vHi")) {
                            TickerSlider(cfg.vHi, { setCfg(cfg.copy(vHi = it)) }, onCommit, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("阴影", "%+.0f".format(cfg.vSh), note="", dirty = cfg.isDirty("vSh")) {
                            TickerSlider(cfg.vSh, { setCfg(cfg.copy(vSh = it)) }, onCommit, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("黑色色阶", "%.0f".format(cfg.vBlk), note="", dirty = cfg.isDirty("vBlk")) {
                            TickerSlider(cfg.vBlk, { setCfg(cfg.copy(vBlk = it)) }, onCommit, 0.0f..50.0f, 1.0f, 5.0f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("白色色阶", "%.0f".format(cfg.vWht), note="", dirty = cfg.isDirty("vWht")) {
                            TickerSlider(cfg.vWht, { setCfg(cfg.copy(vWht = it)) }, onCommit, 0.0f..50.0f, 1.0f, 5.0f, reduceMotion, 0.0f)
                        }
                        SectionLabel("色彩", 1)
                        FpParamBlock("饱和度", "%+.0f".format(cfg.vSat), note="", dirty = cfg.isDirty("vSat")) {
                            TickerSlider(cfg.vSat, { setCfg(cfg.copy(vSat = it)) }, onCommit, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                        }
                        SectionLabel("细节", 3)
                        FpParamBlock("暗角", "%.0f".format(cfg.vVig), note="", dirty = cfg.isDirty("vVig")) {
                            TickerSlider(cfg.vVig, { setCfg(cfg.copy(vVig = it)) }, onCommit, 0.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("锐化", "%.0f".format(cfg.vSharp), note="", dirty = cfg.isDirty("vSharp")) {
                            TickerSlider(cfg.vSharp, { setCfg(cfg.copy(vSharp = it)) }, onCommit, 0.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("纹理", "%.0f".format(cfg.vTex), note="", dirty = cfg.isDirty("vTex")) {
                            TickerSlider(cfg.vTex, { setCfg(cfg.copy(vTex = it)) }, onCommit, 0.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                        }
                }
            if (tab == "frame") {
                        Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                            ToggleRow("片边（引擎一材料）", "135/120 片边专用", cfg.rebateOn, { setCfg(cfg.copy(rebateOn = it)) })
                        }
                        val depOpen_sec1 = sectionOpen.getOrPut("frame|片边 · 引擎一材料") { false }
                        FpDepSection("片边 · 引擎一材料", "片边", 5, cfg.rebateOn, depOpen_sec1, flashGate == "rebateOn",
                            onExpand = { sectionOpen["frame|片边 · 引擎一材料"] = !depOpen_sec1 },
                            onEnable = { setCfg(cfg.copy(rebateOn = true)); flashGate = "rebateOn"; sectionOpen["frame|片边 · 引擎一材料"] = true },
                            onDisabledTap = { note("「片基雾」需要片边，先到本页顶部开启", goSetting = true) }
                        ) {
                            FpParamBlock("片基雾", "%.2f".format(cfg.rebateFog), note="片基灰雾", dirty = cfg.isDirty("rebateFog")) {
                                TickerSlider(cfg.rebateFog, { setCfg(cfg.copy(rebateFog = it)) }, onCommit, 0.0f..4.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("漏光", "%.2f".format(cfg.rebateLeaks), note="卷轴漏光", dirty = cfg.isDirty("rebateLeaks")) {
                                TickerSlider(cfg.rebateLeaks, { setCfg(cfg.copy(rebateLeaks = it)) }, onCommit, 0.0f..4.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("片边张数", "%.0f".format(cfg.rebateFrameNo), note="0=按种子随机", dirty = cfg.isDirty("rebateFrameNo")) {
                                TickerSlider(cfg.rebateFrameNo, { setCfg(cfg.copy(rebateFrameNo = it)) }, onCommit, 0.0f..99.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("片边种子", "%.0f".format(cfg.rebateCamSeed), note="同卷片边字", dirty = cfg.isDirty("rebateCamSeed")) {
                                TickerSlider(cfg.rebateCamSeed, { setCfg(cfg.copy(rebateCamSeed = it)) }, onCommit, 1.0f..999.0f, 1.0f, 10.0f, reduceMotion, 1.0f)
                            }
                            FpParamBlock("帧种子", "%.0f".format(cfg.rebateFrameSeed), note="张数漏光种子", dirty = cfg.isDirty("rebateFrameSeed")) {
                                TickerSlider(cfg.rebateFrameSeed, { setCfg(cfg.copy(rebateFrameSeed = it)) }, onCommit, 1.0f..999.0f, 1.0f, 10.0f, reduceMotion, 1.0f)
                            }
                            FpSectionHead("片边规格 · 135/120", 10)
                            FpChoiceGroup("135 系列", listOf("135" to "135 · 36×24", "135_half" to "135 半格", "135_xpan" to "135 · XPan"), cfg.rebateFormat) { setCfg(cfg.copy(rebateFormat = it)) }
                            FpChoiceGroup("120 系列", listOf("120_645" to "120 · 6×4.5", "120_6x6" to "120 · 6×6", "120_6x7" to "120 · 6×7", "120_6x8" to "120 · 6×8", "120_6x9" to "120 · 6×9", "120_6x12" to "120 · 6×12", "120_6x17" to "120 · 6×17"), cfg.rebateFormat) { setCfg(cfg.copy(rebateFormat = it)) }
                            FpChoiceGroup("片夹", listOf("none" to "无片夹", "black" to "黑色片夹", "open" to "开放"), cfg.rebateCarrier) { setCfg(cfg.copy(rebateCarrier = it)) }
                        }
                        SectionLabel("印刷边框", 0)
                        FpPrintFrameGroup("不印边框", listOf("none" to "不印边框"), cfg.printFrame, cfg.printFrameGate in listOf("super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide"), false) { k ->
                            if (k in listOf("film", "film-positive", "emulsion") && cfg.printFrameGate !in listOf("super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide")) note("需印刷片门 · Super35 / 16mm / Super8 / 4×5 / Instax Mini / Instax Square / Instax Wide", goSetting = true)
                            else setCfg(cfg.copy(printFrame = k))
                        }
                        FpPrintFrameGroup("胶片 / 乳剂边", listOf("film" to "胶片边 · 底片", "film-positive" to "胶片边 · 正像", "emulsion" to "乳剂边 · 片门外", "slide-mount" to "幻灯卡纸 2×2"), cfg.printFrame, cfg.printFrameGate in listOf("super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide"), true) { k ->
                            if (k in listOf("film", "film-positive", "emulsion") && cfg.printFrameGate !in listOf("super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide")) note("需印刷片门 · Super35 / 16mm / Super8 / 4×5 / Instax Mini / Instax Square / Instax Wide", goSetting = true)
                            else setCfg(cfg.copy(printFrame = k))
                        }
                        FpPrintFrameGroup("相纸与留白", listOf("paper-4x6" to "相纸 4×6", "paper-5x7" to "相纸 5×7", "paper-8x10" to "相纸 8×10", "paper-5x5" to "相纸 5×5", "white-mount" to "白色留白", "black-mount" to "黑色留白", "carrier" to "片夹边 · 暗房"), cfg.printFrame, cfg.printFrameGate in listOf("super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide"), false) { k ->
                            if (k in listOf("film", "film-positive", "emulsion") && cfg.printFrameGate !in listOf("super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide")) note("需印刷片门 · Super35 / 16mm / Super8 / 4×5 / Instax Mini / Instax Square / Instax Wide", goSetting = true)
                            else setCfg(cfg.copy(printFrame = k))
                        }
                        FpPrintFrameGroup("社交画布", listOf("social-square" to "方形画布 1:1", "social-portrait" to "竖版 4:5", "social-story" to "故事 9:16"), cfg.printFrame, cfg.printFrameGate in listOf("super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide"), false) { k ->
                            if (k in listOf("film", "film-positive", "emulsion") && cfg.printFrameGate !in listOf("super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide")) note("需印刷片门 · Super35 / 16mm / Super8 / 4×5 / Instax Mini / Instax Square / Instax Wide", goSetting = true)
                            else setCfg(cfg.copy(printFrame = k))
                        }
                        SectionLabel("片框规格（印刷胶片边用）", 0)
                        FpSectionHead("印刷胶片边 · 片门", 7)
                        FpChoiceGroup("电影片门", listOf("super35" to "Super 35", "16mm" to "16 mm", "super8" to "Super 8"), cfg.printFrameGate) { setCfg(cfg.copy(printFrameGate = it)) }
                        FpChoiceGroup("大片幅", listOf("4x5" to "4×5"), cfg.printFrameGate) { setCfg(cfg.copy(printFrameGate = it)) }
                        FpChoiceGroup("一次成像", listOf("instax-mini" to "Instax Mini", "instax-square" to "Instax Square", "instax-wide" to "Instax Wide"), cfg.printFrameGate) { setCfg(cfg.copy(printFrameGate = it)) }
                        val advOpen_sec4 = sectionOpen.getOrPut("frame|相机与帧数") { false }
                        FpAdvSection("相机与帧数", 0, advOpen_sec4, { sectionOpen["frame|相机与帧数"] = !advOpen_sec4 }) {
                            FpChoiceGroup("相机", listOf("panoramic" to "135 / 全景相机", "mediumFormatBack" to "中画幅后背"), cfg.pfCamera) { setCfg(cfg.copy(pfCamera = it)) }
                        }
                        SectionLabel("纸边与取景", 3)
                        FpParamBlock("纸边宽", "%.1f mm".format(cfg.pfMargin), note="相纸留白 mm", dirty = cfg.isDirty("pfMargin")) {
                            TickerSlider(cfg.pfMargin, { setCfg(cfg.copy(pfMargin = it)) }, onCommit, 0.5f..20.0f, 0.5f, 2.0f, reduceMotion, 3.0f)
                        }
                        FpParamBlock("取景 左右", "%+.2f".format(cfg.pfFx), note="片门内左右移", dirty = cfg.isDirty("pfFx")) {
                            TickerSlider(cfg.pfFx, { setCfg(cfg.copy(pfFx = it)) }, onCommit, -1.0f..1.0f, 0.01f, 0.1f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("取景 上下", "%+.2f".format(cfg.pfFy), note="片门内上下移", dirty = cfg.isDirty("pfFy")) {
                            TickerSlider(cfg.pfFy, { setCfg(cfg.copy(pfFy = it)) }, onCommit, -1.0f..1.0f, 0.01f, 0.1f, reduceMotion, 0.0f)
                        }
                        val advOpen_sec6 = sectionOpen.getOrPut("frame|片幅尺度") { false }
                        FpAdvSection("片幅尺度", 0, advOpen_sec6, { sectionOpen["frame|片幅尺度"] = !advOpen_sec6 }) {
                            FpChoiceGroup("片幅尺度", listOf("0" to "不指定", "24.13" to "135 · 24.1 mm", "56" to "120 · 56 mm", "120" to "4×5 · 120 mm"), if (cfg.gaugeMm <= 0f) "0" else "%.2f".format(cfg.gaugeMm)) { setCfg(cfg.copy(gaugeMm = it.toFloat())) }
                        }
                        Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                            ToggleRow("厂印文字", "仅官方表内文字", cfg.edgeText, { setCfg(cfg.copy(edgeText = it)) })
                        }
                        Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                            ToggleRow("日期水印", "有片边印片上，无则印角", cfg.dateOn, { setCfg(cfg.copy(dateOn = it)) })
                        }
                        val depOpen_sec9 = sectionOpen.getOrPut("frame|日期水印 · 文字与版式") { false }
                        FpDepSection("日期水印 · 文字与版式", "日期水印", 0, cfg.dateOn, depOpen_sec9, flashGate == "dateOn",
                            onExpand = { sectionOpen["frame|日期水印 · 文字与版式"] = !depOpen_sec9 },
                            onEnable = { setCfg(cfg.copy(dateOn = true)); flashGate = "dateOn"; sectionOpen["frame|日期水印 · 文字与版式"] = true },
                            onDisabledTap = { note("「日期位置」需要日期水印，先到本页顶部开启", goSetting = true) }
                        ) {
                            FpChoiceGroup("日期位置", listOf("frame" to "画面内", "rebate" to "片边"), cfg.datePlacement) { setCfg(cfg.copy(datePlacement = it)) }
                            FpChoiceGroup("日期角位", listOf("br" to "右下", "bl" to "左下", "tr" to "右上", "tl" to "左上"), cfg.dateCorner) { setCfg(cfg.copy(dateCorner = it)) }
                            FpChoiceGroup("日期样式", listOf("lcd" to "LCD 七段", "dots" to "点阵 dots", "data" to "拍摄数据 data"), cfg.dateStyle) { setCfg(cfg.copy(dateStyle = it)) }
                            FpChoiceGroup("日期颜色", listOf("amber" to "琥珀", "white" to "白", "red" to "红", "green" to "绿"), cfg.dateInk) { setCfg(cfg.copy(dateInk = it)) }
                            DvTextRow("日期文字", cfg.dateText, "留空 = 自动取拍摄日或今天") { setCfg(cfg.copy(dateText = it)) }
                        }
                        val depOpen_sec10 = sectionOpen.getOrPut("frame|日期水印 · 字高与内边距") { false }
                        FpDepSection("日期水印 · 字高与内边距", "日期水印", 3, cfg.dateOn, depOpen_sec10, flashGate == "dateOn",
                            onExpand = { sectionOpen["frame|日期水印 · 字高与内边距"] = !depOpen_sec10 },
                            onEnable = { setCfg(cfg.copy(dateOn = true)); flashGate = "dateOn"; sectionOpen["frame|日期水印 · 字高与内边距"] = true },
                            onDisabledTap = { note("「日期大小」需要日期水印，先到本页顶部开启", goSetting = true) }
                        ) {
                            FpParamBlock("日期大小", "%.2f".format(cfg.dateSize), note="字高倍率", dirty = cfg.isDirty("dateSize")) {
                                TickerSlider(cfg.dateSize, { setCfg(cfg.copy(dateSize = it)) }, onCommit, 0.4f..8.0f, 0.1f, 0.5f, reduceMotion, 1.0f)
                            }
                            FpParamBlock("左右内边距", "%.1f mm".format(cfg.dateInsetX), note="距片门左右", dirty = cfg.isDirty("dateInsetX")) {
                                TickerSlider(cfg.dateInsetX, { setCfg(cfg.copy(dateInsetX = it)) }, onCommit, 0.0f..200.0f, 1.0f, 10.0f, reduceMotion, 3.0f)
                            }
                            FpParamBlock("上下内边距", "%.1f mm".format(cfg.dateInsetY), note="距片门上下", dirty = cfg.isDirty("dateInsetY")) {
                                TickerSlider(cfg.dateInsetY, { setCfg(cfg.copy(dateInsetY = it)) }, onCommit, 0.0f..200.0f, 1.0f, 10.0f, reduceMotion, 2.4f)
                            }
                        }
                }
            if (tab == "sptv") {
                        Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                            ToggleRow("SPTV 趣味水印", "广电水印整层", cfg.sptvOn, { setCfg(cfg.copy(sptvOn = it)) })
                        }
                        SectionLabel("01 一键文案预设", 0)
                        FpChoiceGroup("", listOf("classic" to "经典联播", "spektralab" to "SpektraLab", "citywalk" to "城市漫游"), cfg.sptvPreset) { setCfg(cfg.applySptvPreset(it)) }
                        val advOpen_sec2 = sectionOpen.getOrPut("sptv|02 矢量台标") { false }
                        FpAdvSection("02 矢量台标", 2, advOpen_sec2, { sectionOpen["sptv|02 矢量台标"] = !advOpen_sec2 }) {
                            FpParamBlock("水印不透明度", "%.2f".format(cfg.sptvAlpha), note="整层不透明度", dirty = cfg.isDirty("sptvAlpha")) {
                                TickerSlider(cfg.sptvAlpha, { setCfg(cfg.copy(sptvAlpha = it)) }, onCommit, 0.5f..1.0f, 0.01f, 0.05f, reduceMotion, 0.93f)
                            }
                            FpParamBlock("水印大小", "%.2f".format(cfg.sptvScale), note="按画面宽缩放", dirty = cfg.isDirty("sptvScale")) {
                                TickerSlider(cfg.sptvScale, { setCfg(cfg.copy(sptvScale = it)) }, onCommit, 0.75f..1.3f, 0.01f, 0.05f, reduceMotion, 1.0f)
                            }
                            FpChoiceGroup("台标风格", listOf("classic" to "经典双线", "hd" to "高清透亮", "redp" to "实心红P"), cfg.sptvStyle) { setCfg(cfg.copy(sptvStyle = it)) }
                            FpChoiceGroup("双线壁厚", listOf("thin" to "纤细", "standard" to "标准", "bold" to "加粗"), cfg.sptvWall) { setCfg(cfg.copy(sptvWall = it)) }
                        }
                        SectionLabel("03 水印模块", 0)
                        Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp)) {
                            ToggleRow("台标 SPTV", "手绘双线台标", cfg.sptvBug, { setCfg(cfg.copy(sptvBug = it)) })
                        }
                        Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp)) {
                            ToggleRow("直播角标", "蓝红直播胶囊", cfg.sptvLive, { setCfg(cfg.copy(sptvLive = it)) })
                        }
                        Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp)) {
                            ToggleRow("底部新闻条", "栏目标题跑马灯", cfg.sptvBar, { setCfg(cfg.copy(sptvBar = it)) })
                        }
                        Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp)) {
                            ToggleRow("广电质感融合", "底栏轻微柔化", cfg.sptvBroadcast, { setCfg(cfg.copy(sptvBroadcast = it)) })
                        }
                        SectionLabel("04 文案内容", 0)
                        DvTextRow("频道号", cfg.sptvChannel, "胶囊里的数字，如 13") { setCfg(cfg.copy(sptvChannel = it)) }
                        DvTextRow("栏目", cfg.sptvSub, "台标下方的短词") { setCfg(cfg.copy(sptvSub = it)) }
                        DvTextRow("直播角标", cfg.sptvLiveText, "右上角，留空 = 不画") { setCfg(cfg.copy(sptvLiveText = it)) }
                        DvTextRow("时间", cfg.sptvTime, "底栏红色块") { setCfg(cfg.copy(sptvTime = it)) }
                        DvTextRow("分类", cfg.sptvCat, "底栏紫色导航条") { setCfg(cfg.copy(sptvCat = it)) }
                        DvTextRow("主标题", cfg.sptvHeadline, "底栏白色标题") { setCfg(cfg.copy(sptvHeadline = it)) }
                        DvTextRow("跑马灯", cfg.sptvTicker, "底栏深蓝滚动文字") { setCfg(cfg.copy(sptvTicker = it)) }
                        DvTextRow("右下辅助文字", cfg.sptvMore, "跑马灯右侧") { setCfg(cfg.copy(sptvMore = it)) }
                        DvTextRow("节目中文", cfg.sptvProgZh, "地球模块") { setCfg(cfg.copy(sptvProgZh = it)) }
                        DvTextRow("节目英文", cfg.sptvProgEn, "地球模块第二行") { setCfg(cfg.copy(sptvProgEn = it)) }
                }
                }
            }
        }
        if (tip != null) {
            FpTipBar(tip!!, tipUndo, tipGo, { onUndo(); tip = null; tipUndo = false; tipGo = false }, { scope.launch { tabScroll.animateScrollTo(0) }; tipGo = false })
        }
    }
}

private val FP_GROUPS = listOf<Pair<String, List<Pair<String, String>>>>(
    "胶片" to listOf("films" to "胶片", "media" to "介质"),
    "调色" to listOf("tone" to "影调", "colour" to "色彩", "view" to "观看"),
    "冲洗" to listOf("film" to "冲洗", "grain" to "颗粒", "halo" to "光晕", "lens" to "镜头"),
    "出片" to listOf("paper" to "相纸", "frame" to "边框", "sptv" to "水印"),
)
private val FP_GROUP_OF = mapOf(
    "films" to 0, "media" to 0, "tone" to 1, "colour" to 1, "view" to 1, "film" to 2, "grain" to 2, "halo" to 2, "lens" to 2, "paper" to 3, "frame" to 3, "sptv" to 3
)


// ============================================================================
// Fp —— FotoFilm 面板专用 token（Phase 1 视觉规范 v1.1）
// 字号全集 {11,12,14,26}；圆角三档 {6,10,100}；4/8pt 栅格；
// 三态封顶（静/选/已改动）；accent 只做块，accentText 才做字。
// ============================================================================
private object Fp {
    val micro = Dv.Type.micro       // 11f：弱提示 / 分组头
    val label = Dv.Type.label       // 12f：提示条 / 搜索占位
    val body = Dv.Type.body         // 14f：参数名 / 读数
    val page = Dv.Type.page         // 26f：片名

    val rSm = 6.dp
    val rMd = 10.dp
    val rChip = 100.dp

    val gutter = 16.dp
    val tabH = 48.dp
    val tabGap = 8.dp
    val groupTop = 24.dp
    val groupBottom = 8.dp
    val cardPadH = 16.dp
    val cardPadV = 12.dp

    // groupRule：更正值。夜 hi(0.10f)=White@10%（比底亮 24 级），
    // 亮 lo(0.10f)=Black@10%；原 separator@40% 在暗底只亮 12 级，比旧实现还淡。
    val groupRule: Color get() = Dv.separator
    val track: Color get() = Dv.separator

    // accent=图形块；accentText=选中/激活态文字（亮色 #96590A ≈5.5:1 达 AA）
    val accentText: Color get() = Dv.accentText
    val selectedFill: Color get() = if (DvTheme.night.value) Dv.accent.copy(0.15f) else Dv.accent.copy(0.12f)
    val selectedEdge: Color get() = if (DvTheme.night.value) Dv.accent.copy(0.55f) else Dv.accent.copy(0.65f)
    val idleEdge: Color get() = if (DvTheme.night.value) Dv.label3.copy(0.16f) else Dv.label3.copy(0.22f)
    val disabledInk: Color get() = if (DvTheme.night.value) Dv.label1.copy(0.28f) else Dv.label1.copy(0.30f)
    val raisedCard: Color get() = if (DvTheme.night.value) Dv.panelRaised else Color.White

    val dirtyDot = 4.dp
    val dirtyBarW = 2.dp
    val dirtyBarH = 14.dp
}

@Composable
private fun SectionLabel(text: String, count: Int = -1) {
    Row(
        Modifier.fillMaxWidth().padding(start = Fp.gutter, end = Fp.gutter, top = Fp.groupTop, bottom = Fp.groupBottom),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).height(16.dp).background(Dv.tertiary))
        Spacer(Modifier.width(10.dp))
        Text(text, color = Dv.label1, fontSize = Fp.label.sp,
            fontFamily = Dv.nameSerif, fontWeight = FontWeight.Normal)
        Spacer(Modifier.weight(1f))
        if (count > 0) Text("$count", color = Dv.secondary, fontSize = Fp.micro.sp)
    }
}

@Composable
private fun ChoiceRow(title: String, options: List<Pair<String, String>>, current: String, columns: Int = 3, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 8.dp)) {
        if (title.isNotEmpty()) {
            Text(title, color = Dv.label2, fontSize = Fp.label.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
        }
        options.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(Fp.tabGap)) {
                row.forEach { (k, l) ->
                    Box(Modifier.weight(1f)) { DvChip(l, current == k, { onPick(k) }, size = 11, ink = Fp.accentText) }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, note: String, on: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = if (enabled) Dv.label1 else Fp.disabledInk, fontSize = Fp.body.sp)
            if (note.isNotEmpty()) Text(note, color = Dv.label3, fontSize = Fp.micro.sp, lineHeight = 15.sp)
        }
        Spacer(Modifier.width(8.dp))
        DvToggle(checked = on, onChange = onChange, desc = label, enabled = enabled)
    }
}

@Composable
private fun DvTextRow(label: String, value: String, placeholder: String, onChange: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember(value) { mutableStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 8.dp)) {
        Text(label, color = Dv.label2, fontSize = Fp.label.sp)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(Fp.rMd)).background(Dv.root.copy(alpha = 0.7f))
            .border(0.8.dp, Fp.idleEdge, RoundedCornerShape(Fp.rMd))
            .iosTap { editing = !editing }.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(if (value.isEmpty()) placeholder else value, color = if (value.isEmpty()) Dv.label3 else Dv.label1,
                fontSize = Fp.label.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (editing) {
            Spacer(Modifier.height(4.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(Fp.rSm)).background(Dv.root.copy(alpha = 0.9f))
                .border(0.8.dp, Fp.selectedEdge, RoundedCornerShape(Fp.rSm))
                .padding(horizontal = 8.dp, vertical = 6.dp)) {
                androidx.compose.foundation.text.BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = Dv.label1, fontSize = Fp.label.sp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                DvHistButton("取消", true) { editing = false }
                Spacer(Modifier.width(8.dp))
                DvHistButton("确定", true) { onChange(draft.trim()); editing = false }
            }
        }
    }
}

@Composable
private fun FpAction(text: String, compact: Boolean = false, enabled: Boolean = true,
                     bg: Color? = null, onClick: () -> Unit) {
    Box(
        Modifier.height(44.dp).clip(RoundedCornerShape(Fp.rSm))
            .background(bg ?: Dv.root.copy(alpha = 0.7f))
            .iosTap(enabled = enabled, pressDim = 0.7f) { onClick() }
            .padding(horizontal = if (compact) 10.dp else 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) Fp.accentText else Fp.disabledInk, fontSize = Fp.micro.sp)
    }
}

@Composable
private fun FpParamBlock(title: String, value: String, note: String? = null,
                         dirty: Boolean = false, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().height(24.dp).padding(horizontal = Fp.gutter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(2.dp, 14.dp).background(if (dirty) Dv.accent else Color.Transparent))
            Spacer(Modifier.width(10.dp))
            Text(title, color = Dv.label1, fontSize = Fp.body.sp, maxLines = 1)
            if (!note.isNullOrEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(note, color = Dv.secondary, fontSize = Fp.micro.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            Mono(value, color = Dv.accentText, size = Fp.body,
                modifier = Modifier.widthIn(min = 80.dp).wrapContentWidth(Alignment.End))
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter)) { content() }
    }
}

@Composable
private fun FpAdvSection(title: String, count: Int, expanded: Boolean,
                         onToggle: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().height(44.dp)
                .iosTap(pressDim = 0.72f) { onToggle() }
                .padding(horizontal = Fp.gutter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(3.dp).height(14.dp).background(Dv.tertiary))
            Spacer(Modifier.width(10.dp))
            Text("$title · 进阶 · $count 项 ${if (expanded) "⌃" else "⌄"}",
                color = Dv.label2, fontSize = Fp.micro.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f))
            Text(if (expanded) "收起" else "展开", color = Fp.accentText, fontSize = Fp.micro.sp)
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun FpDepSection(title: String, gateName: String, count: Int, on: Boolean, expanded: Boolean, flash: Boolean,
                         onExpand: () -> Unit, onEnable: () -> Unit, onDisabledTap: () -> Unit,
                         content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).clip(RoundedCornerShape(Fp.rSm)).iosTap { onExpand() }) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    Text(title, color = if (on) Dv.label2 else Fp.disabledInk, fontSize = Fp.body.sp)
                    Spacer(Modifier.height(2.dp))
                    Text("需开启$gateName · $count 项", color = if (on) Dv.label3 else Fp.disabledInk, fontSize = Fp.micro.sp)
                }
            }
            Spacer(Modifier.width(8.dp))
            FpAction(
                text = if (on) (if (expanded) "收起" else "展开") else "开启",
                compact = true,
                bg = if (flash) androidx.compose.ui.graphics.lerp(Dv.root, Dv.accent, 0.10f) else null,
                onClick = { if (on) onExpand() else onEnable() },
            )
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            if (on) content() else FpDisabledArea(onDisabledTap) { content() }
        }
    }
}

@Composable
private fun FpDisabledArea(onTap: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        Column(Modifier.graphicsLayer { alpha = 0.28f }) { content() }
        Box(Modifier.matchParentSize().iosTap(haptic = true) { onTap() })
    }
}

@Composable
private fun FpTipBar(text: String, withUndo: Boolean, goSetting: Boolean,
                     onUndo: () -> Unit, onGo: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 8.dp)
            .clip(RoundedCornerShape(Fp.rMd)).background(Dv.root.copy(alpha = 0.9f))
            .border(0.8.dp, Fp.groupRule, RoundedCornerShape(Fp.rMd))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Dv.label2, fontSize = Fp.label.sp, modifier = Modifier.weight(1f))
        if (goSetting) {
            Spacer(Modifier.width(8.dp))
            FpAction("去设置", compact = true) { onGo() }
        }
        if (withUndo) {
            Spacer(Modifier.width(8.dp))
            FpAction("撤销", compact = true) { onUndo() }
        }
    }
}

@Composable
private fun FpSectionHead(title: String, count: Int) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Dv.label3, fontSize = Fp.micro.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp)
        Spacer(Modifier.width(8.dp))
        Text("$count", color = Dv.label3, fontSize = Fp.micro.sp)
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun FpChoiceGroup(title: String, options: List<Pair<String, String>>, current: String,
                          columns: Int = 3, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 8.dp)) {
        if (title.isNotEmpty()) {
            Text(title, color = Dv.label2, fontSize = Fp.label.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
        }
        options.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(Fp.tabGap)) {
                row.forEach { (k, l) ->
                    Box(Modifier.weight(1f)) {
                        DvChip(l, current == k, { onPick(k) },
                            modifier = Modifier.heightIn(min = 44.dp), size = 11,
                            ink = Fp.accentText)
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun FpPrintFrameGroup(title: String, options: List<Pair<String, String>>, current: String,
                              gateOk: Boolean, gated: Boolean, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp)) {
        if (title.isNotEmpty()) {
            Text(title, color = Dv.label2, fontSize = Fp.label.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
        }
        options.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(Fp.tabGap)) {
                row.forEach { (k, l) ->
                    // 仅当当前 printFrameGate 不属于七大印刷片门时才显示短标；
                    // 条件已满足（默认 super35）时不给矛盾提示。
                    val needsGate = gated && !gateOk && (k == "film" || k == "film-positive" || k == "emulsion")
                    Column(Modifier.weight(1f)) {
                        DvChip(l, current == k, { onPick(k) },
                            modifier = Modifier.heightIn(min = 44.dp), size = 11,
                            ink = Fp.accentText)
                        if (needsGate) {
                            Text("需印刷片门", color = Fp.disabledInk, fontSize = Fp.micro.sp)
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun FpSearchField(query: String, onChange: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 8.dp)
            .height(44.dp).clip(RoundedCornerShape(Fp.rMd))
            .background(Dv.root.copy(alpha = 0.7f))
            .border(0.8.dp, Fp.idleEdge, RoundedCornerShape(Fp.rMd)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.text.BasicTextField(
            value = query,
            onValueChange = onChange,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = Dv.label1, fontSize = Fp.label.sp),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                androidx.compose.foundation.layout.Box {
                    if (query.isEmpty()) {
                        Text("搜索胶片 / 品牌", color = Dv.label3, fontSize = Fp.label.sp)
                    }
                    inner()
                }
            },
        )
    }
}

@Composable
private fun FilmsPane(cfg: FotufilmCfg, onPick: (FotufilmCfg) -> Unit,
                      listState: androidx.compose.foundation.lazy.LazyListState) {
    var query by rememberSaveable { mutableStateOf("") }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var userToggled by remember { mutableStateOf(false) }
    if (opened == null && !userToggled) {
        opened = FotufilmCatalog.groups().firstOrNull { g -> g.second.any { f -> f.id == cfg.filmId } }?.first
    }
    val groups = remember(query) {
        val q = query.trim()
        FotufilmCatalog.groups().mapNotNull { (name, list) ->
            val filtered = if (q.isEmpty()) list else list.filter {
                it.name.contains(q, true) || it.brand.contains(q, true) || it.id.contains(q, true)
            }
            if (filtered.isEmpty()) null else name to filtered
        }
    }
    Column(Modifier.fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState) {
            if (groups.isEmpty()) {
                item {
                    Text("暂无胶片", color = Dv.label3, fontSize = Fp.label.sp,
                        modifier = Modifier.padding(horizontal = Fp.gutter, vertical = 24.dp))
                }
            }
            groups.forEach { (name, list) ->
                item {
                    Row(
                        Modifier.fillMaxWidth().height(44.dp)
                            .padding(horizontal = Fp.gutter)
                            .iosTap(pressDim = 0.7f) { userToggled = true; opened = if (opened == name) null else name },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(3.dp).height(14.dp).background(Dv.tertiary))
                        Spacer(Modifier.width(10.dp))
                        Text(name, color = Dv.label1, fontSize = Fp.label.sp, fontFamily = Dv.nameSerif,
                            fontWeight = FontWeight.Normal, modifier = Modifier.weight(1f))
                        Text("${list.size}", color = Dv.secondary, fontSize = Fp.micro.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(if (opened == name) "⌃" else "⌄", color = Fp.accentText, fontSize = Fp.micro.sp)
                    }
                }
                item {
                    if (query.isNotEmpty() || opened == name) {
                        list.chunked(3).forEach { row ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(Fp.tabGap)) {
                                row.forEach { f -> FilmCard(f, f.id == cfg.filmId, Modifier.weight(1f)) {
                                    onPick(cfg.copy(filmId = f.id, mediumId = FotufilmEngine.defaultMedium(f.id)))
                                } }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

fun FotufilmCfg.applySptvPreset(key: String): FotufilmCfg = when (key) {
    "spektralab" -> copy(sptvPreset = "spektralab", sptvChannel = "01", sptvSub = "胶片", sptvLiveText = "显影",
        sptvProgZh = "胶片联播", sptvProgEn = "SPEKTRALAB", sptvTime = "星期五 22:01",
        sptvCat = "胶卷档案·显影实录", sptvHeadline = "银盐颗粒激发新活力 经典胶片焕发新魅力",
        sptvTicker = "35mm · f/2.0 · 1/125s · ISO 800 · CineStill 800T 实时光谱渲染完成。", sptvMore = "更多配方，敬请关注")
    "citywalk" -> copy(sptvPreset = "citywalk", sptvChannel = "05", sptvSub = "纪实", sptvLiveText = "实拍",
        sptvProgZh = "光影联播", sptvProgEn = "CITY ARCHIVE", sptvTime = "星期五 18:24",
        sptvCat = "城市观察·落日实拍", sptvHeadline = "晚霞天际线刷新颜值 街头光影定格城市瞬间",
        sptvTicker = "今日光照条件良好，建议携带 35mm 镜头出门扫街拍摄。", sptvMore = "更多样片，敬请关注")
    else -> copy(sptvPreset = "classic", sptvChannel = "13", sptvSub = "新闻", sptvLiveText = "直播",
        sptvProgZh = "新闻联播", sptvProgEn = "XINWEN LIANBO", sptvTime = "星期五  20:03",
        sptvCat = "各地新貌·城市发展", sptvHeadline = "文旅融合激发新活力 传统文化焕发新魅力",
        sptvTicker = "今年以来，我国经济运行总体平稳，高质量发展扎实推进。", sptvMore = "更多资讯，敬请关注")
}

@Composable
private fun FilmGroup(name: String, list: List<FotuFilm.Stock>, currentId: String, onPick: (FotuFilm.Stock) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = Dv.label2, fontSize = Fp.label.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp)
            Spacer(Modifier.width(8.dp))
            Text("${list.size}", color = Dv.label3, fontSize = Fp.micro.sp)
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(2.dp))
        }
        list.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(Fp.tabGap)) {
                row.forEach { f -> FilmCard(f, f.id == currentId, Modifier.weight(1f)) { onPick(f) } }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/**
 * 引擎二的胶片 id（portra400 / ektar100）归一到引擎一 filmPackage 能认的命名
 * （kodak_portra400 / kodak_ektar100），这样两个引擎画的是同一只胶片盒。
 * 数据源是引擎二的 brand / monochrome / reversal / reflection，不再另起一套配色。
 */
private fun filmKitId(f: FotuFilm.Stock): String {
    val id = f.id
    if (f.monochrome) return when {
        id.contains("trix") -> "kodak_tri_x_400"
        id.contains("tmax") -> "kodak_tmax_100"
        id.contains("acros") -> "fujifilm_neopan_acros_100_ii"
        id.contains("hp5") -> "ilford_hp5_plus_400"
        id.contains("delta") -> "ilford_delta_3200"
        id.contains("fp4") -> "ilford_fp4_plus_125"
        id.contains("doublex") -> "kodak_double_x_5222"
        else -> "ilford_pan_f_plus_50"
    }
    if (f.reflection) return "instax_$id"
    if (id.contains("vision")) return "kodak_vision3_$id"
    if (id.contains("eterna")) return "fujifilm_eterna_$id"
    if (f.reversal) return when {
        id.contains("velvia") -> "fujifilm_velvia50"
        id.contains("provia") -> "fujifilm_provia100f"
        id.contains("astia") -> "fujifilm_astia100f"
        id.contains("ektachrome") || id.contains("kodachrome") -> "kodak_ektachrome100"
        else -> "fujifilm_$id"
    }
    if (id.startsWith("cinestill")) return id
    if (f.brand.contains("Fujifilm") || id.contains("superia") || id.contains("reala") || id.contains("pro")) return "fujifilm_$id"
    if (f.brand.contains("Kodak") || id.contains("portra") || id.contains("ektar") || id.contains("gold") || id.contains("ultramax")) return "kodak_$id"
    return id
}

@Composable
private fun FilmCard(f: FotuFilm.Stock, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    // 和引擎一、相机选片页调用同一个 FilmPackageArt —— 同一只胶片盒，不是另一套卡。
    // 选中态沿用引擎一的 2dp 琥珀环：环是"框住"，不是"贴条"，和圆角同曲率。
    val shape = RoundedCornerShape(Fp.rMd)
    val ring = if (selected) 2.dp else 1.dp
    val ringColor = if (selected) Dv.accent else Fp.idleEdge
    Column(modifier.clip(shape)
        .background(if (selected) Fp.raisedCard else Dv.panel)
        .border(ring, ringColor, shape)
        .fpEtchedEdge(selected, with(androidx.compose.ui.platform.LocalDensity.current) { Fp.rMd.toPx() })
        .iosTap(pressDim = 0.72f) { onClick() }
        .padding(8.dp)) {
        FilmPackageArt(filmKitId(f), Modifier.fillMaxWidth().aspectRatio(1.35f), showSpeed = true)
        Spacer(Modifier.height(6.dp))
        Text(f.name, color = if (selected) Fp.accentText else Dv.label1, fontSize = Fp.body.sp,
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(2.dp))
        Text(f.brand + (f.kindMark().takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""),
            color = Dv.label3, fontSize = Fp.micro.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MediumGroup(name: String, note: String, items: List<String>, current: String, onPick: (String) -> Unit) {
    if (items.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = Dv.label2, fontSize = Fp.label.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp)
            Spacer(Modifier.width(8.dp))
            Text(note, color = Dv.label3, fontSize = Fp.micro.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        items.forEach { m ->
            val selected = m == current
            val shape = RoundedCornerShape(Fp.rMd)
            Row(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp).clip(shape)
                .background(if (selected) Fp.selectedFill else Color.Transparent)
                .border(0.8.dp, if (selected) Fp.selectedEdge else Fp.idleEdge, shape)
                .iosTap(pressDim = 0.72f) { onPick(m) }.padding(horizontal = Fp.cardPadH, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(FotufilmEngine.mediumLabel(m), color = if (selected) Fp.accentText else Dv.label1, fontSize = Fp.body.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(2.dp))
                    Text(FotufilmEngine.mediumNote(m), color = Dv.label3, fontSize = Fp.micro.sp, lineHeight = 15.sp)
                }
                if (selected) Text("已选", color = Fp.accentText, fontSize = Fp.micro.sp, letterSpacing = 0.4.sp)
            }
        }
    }
}

object FotufilmRecipe {
    fun snapshot(cfg: FotufilmCfg): String {
        val o = JSONObject()
        o.put("filmId", cfg.filmId); o.put("mediumId", cfg.mediumId); o.put("printLight", cfg.printLight)
        o.put("digitalRef", cfg.digitalRef); o.put("printFrame", cfg.printFrame)
        o.put("printFrameGate", cfg.printFrameGate); o.put("gaugeMm", cfg.gaugeMm.toDouble())
        o.put("gradeEncoded", cfg.gradeEncoded); o.put("pfCamera", cfg.pfCamera)
        o.put("pushStops", cfg.pushStops.toDouble())
        o.put("rebateFormat", cfg.rebateFormat); o.put("rebateHoles", cfg.rebateHoles); o.put("rebateCarrier", cfg.rebateCarrier)
    o.put("dateText", cfg.dateText); o.put("dateInk", cfg.dateInk); o.put("datePlacement", cfg.datePlacement)
    o.put("dateCorner", cfg.dateCorner); o.put("dateStyle", cfg.dateStyle)
    o.put("sptvPreset", cfg.sptvPreset); o.put("sptvStyle", cfg.sptvStyle); o.put("sptvWall", cfg.sptvWall)
    o.put("sptvChannel", cfg.sptvChannel); o.put("sptvSub", cfg.sptvSub); o.put("sptvLiveText", cfg.sptvLiveText)
    o.put("sptvTime", cfg.sptvTime); o.put("sptvCat", cfg.sptvCat); o.put("sptvHeadline", cfg.sptvHeadline)
    o.put("sptvTicker", cfg.sptvTicker); o.put("sptvMore", cfg.sptvMore)
    o.put("sptvProgZh", cfg.sptvProgZh); o.put("sptvProgEn", cfg.sptvProgEn)

        o.put("exposureEv", cfg.exposureEv.toDouble())
        o.put("highlights", cfg.highlights.toDouble())
        o.put("shadows", cfg.shadows.toDouble())
        o.put("shadowDetail", cfg.shadowDetail.toDouble())
        o.put("highlightDetail", cfg.highlightDetail.toDouble())
        o.put("printCorrection", cfg.printCorrection.toDouble())
        o.put("blackPoint", cfg.blackPoint.toDouble())
        o.put("whitePoint", cfg.whitePoint.toDouble())
        o.put("saturation", cfg.saturation.toDouble())
        o.put("vibrance", cfg.vibrance.toDouble())
        o.put("warmth", cfg.warmth.toDouble())
        o.put("tint", cfg.tint.toDouble())
        o.put("couplers", cfg.couplers.toDouble())
        o.put("gradeLift", cfg.gradeLift.toDouble())
        o.put("gradeGain", cfg.gradeGain.toDouble())
        o.put("preflash", cfg.preflash.toDouble())
        o.put("expiredYears", cfg.expiredYears.toDouble())
        o.put("bleach", cfg.bleach.toDouble())
        o.put("filmStrength", cfg.filmStrength.toDouble())
        o.put("grain", cfg.grain.toDouble())
        o.put("grainSize", cfg.grainSize.toDouble())
        o.put("grainColour", cfg.grainColour.toDouble())
        o.put("grainSoft", cfg.grainSoft.toDouble())
        o.put("grainR", cfg.grainR.toDouble())
        o.put("grainG", cfg.grainG.toDouble())
        o.put("grainB", cfg.grainB.toDouble())
        o.put("mottle", cfg.mottle.toDouble())
        o.put("halation", cfg.halation.toDouble())
        o.put("halationColour", cfg.halationColour.toDouble())
        o.put("couplerReach", cfg.couplerReach.toDouble())
        o.put("couplerRG", cfg.couplerRG.toDouble())
        o.put("couplerGB", cfg.couplerGB.toDouble())
        o.put("couplerSelf", cfg.couplerSelf.toDouble())
        o.put("fringe", cfg.fringe.toDouble())
        o.put("fringeRadius", cfg.fringeRadius.toDouble())
        o.put("printerLamp", cfg.printerLamp.toDouble())
        o.put("printerM", cfg.printerM.toDouble())
        o.put("printerY", cfg.printerY.toDouble())
        o.put("printerEv", cfg.printerEv.toDouble())
        o.put("printerR", cfg.printerR.toDouble())
        o.put("printerG", cfg.printerG.toDouble())
        o.put("printerB", cfg.printerB.toDouble())
        o.put("printerPreflash", cfg.printerPreflash.toDouble())
        o.put("vTemp", cfg.vTemp.toDouble())
        o.put("vTint", cfg.vTint.toDouble())
        o.put("vExp", cfg.vExp.toDouble())
        o.put("vCon", cfg.vCon.toDouble())
        o.put("vBri", cfg.vBri.toDouble())
        o.put("vSat", cfg.vSat.toDouble())
        o.put("vHi", cfg.vHi.toDouble())
        o.put("vSh", cfg.vSh.toDouble())
        o.put("vBlk", cfg.vBlk.toDouble())
        o.put("vWht", cfg.vWht.toDouble())
        o.put("vVig", cfg.vVig.toDouble())
        o.put("vSharp", cfg.vSharp.toDouble())
        o.put("vTex", cfg.vTex.toDouble())
        o.put("pfFrames", cfg.pfFrames.toDouble())
        o.put("pfMargin", cfg.pfMargin.toDouble())
        o.put("pfFx", cfg.pfFx.toDouble())
        o.put("pfFy", cfg.pfFy.toDouble())
        o.put("rebateFog", cfg.rebateFog.toDouble())
        o.put("rebateLeaks", cfg.rebateLeaks.toDouble())
        o.put("rebateFrameNo", cfg.rebateFrameNo.toDouble())
        o.put("rebateFNum", cfg.rebateFNum.toDouble())
        o.put("rebateCamSeed", cfg.rebateCamSeed.toDouble())
        o.put("rebateFrameSeed", cfg.rebateFrameSeed.toDouble())
        o.put("dateSize", cfg.dateSize.toDouble())
        o.put("dateEv", cfg.dateEv.toDouble())
        o.put("dateInsetX", cfg.dateInsetX.toDouble())
        o.put("dateInsetY", cfg.dateInsetY.toDouble())
        o.put("sptvAlpha", cfg.sptvAlpha.toDouble())
        o.put("sptvScale", cfg.sptvScale.toDouble())
        o.put("localTone", cfg.localTone)
        o.put("filmGrain", cfg.filmGrain)
        o.put("condenser", cfg.condenser)
        o.put("printer", cfg.printer)
        o.put("edgeText", cfg.edgeText)
        o.put("rebateOn", cfg.rebateOn)
        o.put("dateOn", cfg.dateOn)
        o.put("sptvOn", cfg.sptvOn)
        o.put("sptvBroadcast", cfg.sptvBroadcast)
        o.put("sptvBug", cfg.sptvBug)
        o.put("sptvLive", cfg.sptvLive)
        o.put("sptvBar", cfg.sptvBar)
        return o.toString()
    }
    fun apply(json: String, base: FotufilmCfg): FotufilmCfg = runCatching {
        val o = JSONObject(json)
        base.copy(
            filmId = o.optString("filmId", base.filmId),
            mediumId = o.optString("mediumId", base.mediumId),
            printLight = o.optString("printLight", base.printLight),
            digitalRef = o.optString("digitalRef", base.digitalRef),
            printFrame = o.optString("printFrame", base.printFrame),
            printFrameGate = o.optString("printFrameGate", base.printFrameGate),
            gaugeMm = o.optDouble("gaugeMm", base.gaugeMm.toDouble()).toFloat(),
            gradeEncoded = o.optBoolean("gradeEncoded", base.gradeEncoded),
            pfCamera = o.optString("pfCamera", base.pfCamera),
            pushStops = o.optDouble("pushStops", base.pushStops.toDouble()).toFloat(),
            rebateFormat = o.optString("rebateFormat", base.rebateFormat),
            rebateHoles = o.optString("rebateHoles", base.rebateHoles),
            rebateCarrier = o.optString("rebateCarrier", base.rebateCarrier),
            dateText = o.optString("dateText", base.dateText),
            dateInk = o.optString("dateInk", base.dateInk),
            datePlacement = o.optString("datePlacement", base.datePlacement),
            dateCorner = o.optString("dateCorner", base.dateCorner),
            dateStyle = o.optString("dateStyle", base.dateStyle),
            sptvPreset = o.optString("sptvPreset", base.sptvPreset),
            sptvStyle = o.optString("sptvStyle", base.sptvStyle),
            sptvWall = o.optString("sptvWall", base.sptvWall),
            sptvChannel = o.optString("sptvChannel", base.sptvChannel),
            sptvSub = o.optString("sptvSub", base.sptvSub),
            sptvLiveText = o.optString("sptvLiveText", base.sptvLiveText),
            sptvTime = o.optString("sptvTime", base.sptvTime),
            sptvCat = o.optString("sptvCat", base.sptvCat),
            sptvHeadline = o.optString("sptvHeadline", base.sptvHeadline),
            sptvTicker = o.optString("sptvTicker", base.sptvTicker),
            sptvMore = o.optString("sptvMore", base.sptvMore),
            sptvProgZh = o.optString("sptvProgZh", base.sptvProgZh),
            sptvProgEn = o.optString("sptvProgEn", base.sptvProgEn),
            exposureEv = o.optDouble("exposureEv", base.exposureEv.toDouble()).toFloat(),
            highlights = o.optDouble("highlights", base.highlights.toDouble()).toFloat(),
            shadows = o.optDouble("shadows", base.shadows.toDouble()).toFloat(),
            shadowDetail = o.optDouble("shadowDetail", base.shadowDetail.toDouble()).toFloat(),
            highlightDetail = o.optDouble("highlightDetail", base.highlightDetail.toDouble()).toFloat(),
            printCorrection = o.optDouble("printCorrection", base.printCorrection.toDouble()).toFloat(),
            blackPoint = o.optDouble("blackPoint", base.blackPoint.toDouble()).toFloat(),
            whitePoint = o.optDouble("whitePoint", base.whitePoint.toDouble()).toFloat(),
            saturation = o.optDouble("saturation", base.saturation.toDouble()).toFloat(),
            vibrance = o.optDouble("vibrance", base.vibrance.toDouble()).toFloat(),
            warmth = o.optDouble("warmth", base.warmth.toDouble()).toFloat(),
            tint = o.optDouble("tint", base.tint.toDouble()).toFloat(),
            couplers = o.optDouble("couplers", base.couplers.toDouble()).toFloat(),
            gradeLift = o.optDouble("gradeLift", base.gradeLift.toDouble()).toFloat(),
            gradeGain = o.optDouble("gradeGain", base.gradeGain.toDouble()).toFloat(),
            preflash = o.optDouble("preflash", base.preflash.toDouble()).toFloat(),
            expiredYears = o.optDouble("expiredYears", base.expiredYears.toDouble()).toFloat(),
            bleach = o.optDouble("bleach", base.bleach.toDouble()).toFloat(),
            filmStrength = o.optDouble("filmStrength", base.filmStrength.toDouble()).toFloat(),
            grain = o.optDouble("grain", base.grain.toDouble()).toFloat(),
            grainSize = o.optDouble("grainSize", base.grainSize.toDouble()).toFloat(),
            grainColour = o.optDouble("grainColour", base.grainColour.toDouble()).toFloat(),
            grainSoft = o.optDouble("grainSoft", base.grainSoft.toDouble()).toFloat(),
            grainR = o.optDouble("grainR", base.grainR.toDouble()).toFloat(),
            grainG = o.optDouble("grainG", base.grainG.toDouble()).toFloat(),
            grainB = o.optDouble("grainB", base.grainB.toDouble()).toFloat(),
            mottle = o.optDouble("mottle", base.mottle.toDouble()).toFloat(),
            halation = o.optDouble("halation", base.halation.toDouble()).toFloat(),
            halationColour = o.optDouble("halationColour", base.halationColour.toDouble()).toFloat(),
            couplerReach = o.optDouble("couplerReach", base.couplerReach.toDouble()).toFloat(),
            couplerRG = o.optDouble("couplerRG", base.couplerRG.toDouble()).toFloat(),
            couplerGB = o.optDouble("couplerGB", base.couplerGB.toDouble()).toFloat(),
            couplerSelf = o.optDouble("couplerSelf", base.couplerSelf.toDouble()).toFloat(),
            fringe = o.optDouble("fringe", base.fringe.toDouble()).toFloat(),
            fringeRadius = o.optDouble("fringeRadius", base.fringeRadius.toDouble()).toFloat(),
            printerLamp = o.optDouble("printerLamp", base.printerLamp.toDouble()).toFloat(),
            printerM = o.optDouble("printerM", base.printerM.toDouble()).toFloat(),
            printerY = o.optDouble("printerY", base.printerY.toDouble()).toFloat(),
            printerEv = o.optDouble("printerEv", base.printerEv.toDouble()).toFloat(),
            printerR = o.optDouble("printerR", base.printerR.toDouble()).toFloat(),
            printerG = o.optDouble("printerG", base.printerG.toDouble()).toFloat(),
            printerB = o.optDouble("printerB", base.printerB.toDouble()).toFloat(),
            printerPreflash = o.optDouble("printerPreflash", base.printerPreflash.toDouble()).toFloat(),
            vTemp = o.optDouble("vTemp", base.vTemp.toDouble()).toFloat(),
            vTint = o.optDouble("vTint", base.vTint.toDouble()).toFloat(),
            vExp = o.optDouble("vExp", base.vExp.toDouble()).toFloat(),
            vCon = o.optDouble("vCon", base.vCon.toDouble()).toFloat(),
            vBri = o.optDouble("vBri", base.vBri.toDouble()).toFloat(),
            vSat = o.optDouble("vSat", base.vSat.toDouble()).toFloat(),
            vHi = o.optDouble("vHi", base.vHi.toDouble()).toFloat(),
            vSh = o.optDouble("vSh", base.vSh.toDouble()).toFloat(),
            vBlk = o.optDouble("vBlk", base.vBlk.toDouble()).toFloat(),
            vWht = o.optDouble("vWht", base.vWht.toDouble()).toFloat(),
            vVig = o.optDouble("vVig", base.vVig.toDouble()).toFloat(),
            vSharp = o.optDouble("vSharp", base.vSharp.toDouble()).toFloat(),
            vTex = o.optDouble("vTex", base.vTex.toDouble()).toFloat(),
            pfFrames = o.optDouble("pfFrames", base.pfFrames.toDouble()).toFloat(),
            pfMargin = o.optDouble("pfMargin", base.pfMargin.toDouble()).toFloat(),
            pfFx = o.optDouble("pfFx", base.pfFx.toDouble()).toFloat(),
            pfFy = o.optDouble("pfFy", base.pfFy.toDouble()).toFloat(),
            rebateFog = o.optDouble("rebateFog", base.rebateFog.toDouble()).toFloat(),
            rebateLeaks = o.optDouble("rebateLeaks", base.rebateLeaks.toDouble()).toFloat(),
            rebateFrameNo = o.optDouble("rebateFrameNo", base.rebateFrameNo.toDouble()).toFloat(),
            rebateFNum = o.optDouble("rebateFNum", base.rebateFNum.toDouble()).toFloat(),
            rebateCamSeed = o.optDouble("rebateCamSeed", base.rebateCamSeed.toDouble()).toFloat(),
            rebateFrameSeed = o.optDouble("rebateFrameSeed", base.rebateFrameSeed.toDouble()).toFloat(),
            dateSize = o.optDouble("dateSize", base.dateSize.toDouble()).toFloat(),
            dateEv = o.optDouble("dateEv", base.dateEv.toDouble()).toFloat(),
            dateInsetX = o.optDouble("dateInsetX", base.dateInsetX.toDouble()).toFloat(),
            dateInsetY = o.optDouble("dateInsetY", base.dateInsetY.toDouble()).toFloat(),
            sptvAlpha = o.optDouble("sptvAlpha", base.sptvAlpha.toDouble()).toFloat(),
            sptvScale = o.optDouble("sptvScale", base.sptvScale.toDouble()).toFloat(),
            localTone = o.optBoolean("localTone", base.localTone),
            filmGrain = o.optBoolean("filmGrain", base.filmGrain),
            condenser = o.optBoolean("condenser", base.condenser),
            printer = o.optBoolean("printer", base.printer),
            edgeText = o.optBoolean("edgeText", base.edgeText),
            rebateOn = o.optBoolean("rebateOn", base.rebateOn),
            dateOn = o.optBoolean("dateOn", base.dateOn),
            sptvOn = o.optBoolean("sptvOn", base.sptvOn),
            sptvBroadcast = o.optBoolean("sptvBroadcast", base.sptvBroadcast),
            sptvBug = o.optBoolean("sptvBug", base.sptvBug),
            sptvLive = o.optBoolean("sptvLive", base.sptvLive),
            sptvBar = o.optBoolean("sptvBar", base.sptvBar),
        )
    }.getOrDefault(base)
}
