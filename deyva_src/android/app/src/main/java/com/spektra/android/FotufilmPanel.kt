package com.spektra.android

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spektralab.engine.FotuFilm
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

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
    // 三段式调色（上游 ColorGrade）：阴影 / 中间调 / 高光 × 冷暖 / 绿品 / 明暗。
    val gradeShadowsWarmth: Float = 0.0f,
    val gradeShadowsTint: Float = 0.0f,
    val gradeShadowsLevel: Float = 0.0f,
    val gradeMidtonesWarmth: Float = 0.0f,
    val gradeMidtonesTint: Float = 0.0f,
    val gradeMidtonesLevel: Float = 0.0f,
    val gradeHighlightsWarmth: Float = 0.0f,
    val gradeHighlightsTint: Float = 0.0f,
    val gradeHighlightsLevel: Float = 0.0f,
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
    val pfFrameNo: Float = 1.0f,
    val pfMargin: Float = 1.0f,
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
    val printFrameGate: String = "135",
    val gradeEncoded: Boolean = false,
    val pfCamera: String = "panoramic",
    val gaugeMm: Float = 0f,
    val diffusionFamily: String = "none",
    val diffusionGrade: Float = 0.19f,
    val diffusionStrength: Float = 1.0f,
    val diffusionFocal: Float = 50f,
    // Shitsukan Diffusion Kit 1.0.2（MIT）配方参数，仅 diffusionFamily == "shitsukan" 时生效
    val shitsukanThreshold: Float = 0.70f,
    val shitsukanSoftness: Float = 0.20f,
    val shitsukanVeil: Float = 0.08f,
    val shitsukanHighlightStart: Float = 0.65f,
    val shitsukanDesat: Float = 0.35f,
    val shitsukanBlackSuppress: Float = 0.80f,
    val shitsukanBloomGain: Float = 1.00f,
    val shitsukanRadius: Float = 1.00f,
    val scanNegative: Boolean = false,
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
    // ---- r171.9.60 色彩前置 / 扫描扩展 / 局部选区 / 片幅 / 几何 ----
    val wbKelvin: Float = 6504f,
    val wbTint: Float = 0f,
    val sceneLight: String = "native",
    val sceneKelvin: Float = 5500f,
    val wrattenFilter: String = "none",
    val filmFormat: String = "orig",
    val geoRotate: Int = 0,
    val geoFlipH: Boolean = false,
    val geoFlipV: Boolean = false,
    val geoStraighten: Float = 0f,
    val geoPerspV: Float = 0f,
    val geoPerspH: Float = 0f,
    val scanContrast: Float = 0.6f,
    val scanLight: String = "white",
    val scanNeutralize: Float = 0f,
    val scanTrimLow: Float = 0f,
    val scanTrimHigh: Float = 0f,
    val selOn: Boolean = false,
    val selKind: String = "colour",
    val selU: Float = 0.5f,
    val selV: Float = 0.5f,
    val selRange: Float = 0.25f,
    val selSoft: Float = 0.5f,
    val selEv: Float = 0f,
    val selWarmth: Float = 0f,
    val selTint: Float = 0f,
    val selHighlights: Float = 0f,
    val selShadows: Float = 0f,
    val selSaturation: Float = 1f,
    val selVibrance: Float = 0f,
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
    "tone" -> copy(exposureEv = 0.0f, highlights = 0.0f, shadows = 0.0f, shadowDetail = 0.0f, highlightDetail = 0.0f, printCorrection = 0.0f, filmStrength = 1.0f, digitalRef = "",
        geoRotate = 0, geoFlipH = false, geoFlipV = false, geoStraighten = 0f, geoPerspV = 0f, geoPerspH = 0f, filmFormat = "orig")
    "colour" -> copy(saturation = 1.0f, vibrance = 0.0f, warmth = 0.0f, tint = 0.0f, couplers = 1.0f,
        gradeLift = 0.0f, gradeGain = 0.0f, gradeEncoded = false,
        gradeShadowsWarmth = 0.0f, gradeShadowsTint = 0.0f, gradeShadowsLevel = 0.0f,
        gradeMidtonesWarmth = 0.0f, gradeMidtonesTint = 0.0f, gradeMidtonesLevel = 0.0f,
        gradeHighlightsWarmth = 0.0f, gradeHighlightsTint = 0.0f, gradeHighlightsLevel = 0.0f,
        blackPoint = 0.0f, whitePoint = 1.0f,
        wbKelvin = 6504f, wbTint = 0f, sceneLight = "native", sceneKelvin = 5500f,
        selOn = false, selKind = "colour", selU = 0.5f, selV = 0.5f, selRange = 0.25f, selSoft = 0.5f,
        selEv = 0f, selWarmth = 0f, selTint = 0f, selHighlights = 0f, selShadows = 0f, selSaturation = 1f, selVibrance = 0f)
    "film" -> copy(pushStops = 0f, preflash = 0.0f, expiredYears = 0.0f, bleach = 0.0f, localTone = true, scanNegative = false,
        scanContrast = 0.6f, scanLight = "white", scanNeutralize = 0f, scanTrimLow = 0f, scanTrimHigh = 0f)
    "grain" -> copy(grain = 1.0f, grainSize = 1.0f, filmGrain = false, grainColour = 1.0f, grainSoft = 1.0f, grainR = 1.0f, grainG = 1.0f, grainB = 1.0f, mottle = 0.0f)
    "halo" -> copy(halation = 1.0f, halationColour = 0.0f, couplerReach = 1.0f, couplerRG = 1.0f, couplerGB = 1.0f, couplerSelf = 1.0f)
    "lens" -> copy(fringe = 0.0f, fringeRadius = 100.0f, condenser = false, diffusionFamily = "none", diffusionGrade = 0.19f, diffusionStrength = 1.0f, diffusionFocal = 50f,
        shitsukanThreshold = 0.70f, shitsukanSoftness = 0.20f, shitsukanVeil = 0.08f, shitsukanHighlightStart = 0.65f,
        shitsukanDesat = 0.35f, shitsukanBlackSuppress = 0.80f, shitsukanBloomGain = 1.00f, shitsukanRadius = 1.00f, wrattenFilter = "none")
    "paper" -> copy(printer = false, printerLamp = 3200.0f, printerM = 0.4f, printerY = 0.5f, printerEv = 0.0f, printerR = 25.0f, printerG = 25.0f, printerB = 25.0f, printerPreflash = 0.0f, printLight = "", digitalRef = "")
    "view" -> copy(vTemp = 0.0f, vTint = 0.0f, vExp = 0.0f, vCon = 0.0f, vBri = 0.0f, vSat = 0.0f, vHi = 0.0f, vSh = 0.0f, vBlk = 0.0f, vWht = 0.0f, vVig = 0.0f, vSharp = 0.0f, vTex = 0.0f)
    "frame" -> copy(printFrame = "none", printFrameGate = "135", gaugeMm = 0f, pfCamera = "panoramic", pfFrames = 1.0f, pfFrameNo = 1.0f, pfMargin = 1.0f, pfFx = 0.0f, pfFy = 0.0f, edgeText = true, rebateOn = false, rebateFormat = "135", rebateHoles = "white", rebateCarrier = "none", rebateFog = 0.0f, rebateLeaks = 0.0f, rebateFrameNo = 0.0f, rebateFNum = 0.0f, rebateCamSeed = 1.0f, rebateFrameSeed = 1.0f, dateOn = false, dateText = "", dateInk = "amber", datePlacement = "frame", dateCorner = "br", dateStyle = "lcd", dateSize = 1.0f, dateEv = 5.5f, dateInsetX = 3.0f, dateInsetY = 2.4f)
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
    "gradeShadowsWarmth" -> gradeShadowsWarmth != FOTO_DEFAULT.gradeShadowsWarmth
    "gradeShadowsTint" -> gradeShadowsTint != FOTO_DEFAULT.gradeShadowsTint
    "gradeShadowsLevel" -> gradeShadowsLevel != FOTO_DEFAULT.gradeShadowsLevel
    "gradeMidtonesWarmth" -> gradeMidtonesWarmth != FOTO_DEFAULT.gradeMidtonesWarmth
    "gradeMidtonesTint" -> gradeMidtonesTint != FOTO_DEFAULT.gradeMidtonesTint
    "gradeMidtonesLevel" -> gradeMidtonesLevel != FOTO_DEFAULT.gradeMidtonesLevel
    "gradeHighlightsWarmth" -> gradeHighlightsWarmth != FOTO_DEFAULT.gradeHighlightsWarmth
    "gradeHighlightsTint" -> gradeHighlightsTint != FOTO_DEFAULT.gradeHighlightsTint
    "gradeHighlightsLevel" -> gradeHighlightsLevel != FOTO_DEFAULT.gradeHighlightsLevel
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
    "pfFrameNo" -> pfFrameNo != FOTO_DEFAULT.pfFrameNo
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
    "diffusionFamily" -> diffusionFamily != FOTO_DEFAULT.diffusionFamily
    "diffusionGrade" -> diffusionGrade != FOTO_DEFAULT.diffusionGrade
    "diffusionStrength" -> diffusionStrength != FOTO_DEFAULT.diffusionStrength
    "diffusionFocal" -> diffusionFocal != FOTO_DEFAULT.diffusionFocal
    "shitsukanThreshold" -> shitsukanThreshold != FOTO_DEFAULT.shitsukanThreshold
    "shitsukanSoftness" -> shitsukanSoftness != FOTO_DEFAULT.shitsukanSoftness
    "shitsukanVeil" -> shitsukanVeil != FOTO_DEFAULT.shitsukanVeil
    "shitsukanHighlightStart" -> shitsukanHighlightStart != FOTO_DEFAULT.shitsukanHighlightStart
    "shitsukanDesat" -> shitsukanDesat != FOTO_DEFAULT.shitsukanDesat
    "shitsukanBlackSuppress" -> shitsukanBlackSuppress != FOTO_DEFAULT.shitsukanBlackSuppress
    "shitsukanBloomGain" -> shitsukanBloomGain != FOTO_DEFAULT.shitsukanBloomGain
    "shitsukanRadius" -> shitsukanRadius != FOTO_DEFAULT.shitsukanRadius
    "scanNegative" -> scanNegative != FOTO_DEFAULT.scanNegative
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
    "wbKelvin" -> wbKelvin != FOTO_DEFAULT.wbKelvin
    "wbTint" -> wbTint != FOTO_DEFAULT.wbTint
    "sceneLight" -> sceneLight != FOTO_DEFAULT.sceneLight
    "sceneKelvin" -> sceneKelvin != FOTO_DEFAULT.sceneKelvin
    "wrattenFilter" -> wrattenFilter != FOTO_DEFAULT.wrattenFilter
    "filmFormat" -> filmFormat != FOTO_DEFAULT.filmFormat
    "geoRotate" -> geoRotate != FOTO_DEFAULT.geoRotate
    "geoFlipH" -> geoFlipH != FOTO_DEFAULT.geoFlipH
    "geoFlipV" -> geoFlipV != FOTO_DEFAULT.geoFlipV
    "geoStraighten" -> geoStraighten != FOTO_DEFAULT.geoStraighten
    "geoPerspV" -> geoPerspV != FOTO_DEFAULT.geoPerspV
    "geoPerspH" -> geoPerspH != FOTO_DEFAULT.geoPerspH
    "scanContrast" -> scanContrast != FOTO_DEFAULT.scanContrast
    "scanLight" -> scanLight != FOTO_DEFAULT.scanLight
    "scanNeutralize" -> scanNeutralize != FOTO_DEFAULT.scanNeutralize
    "scanTrimLow" -> scanTrimLow != FOTO_DEFAULT.scanTrimLow
    "scanTrimHigh" -> scanTrimHigh != FOTO_DEFAULT.scanTrimHigh
    "selOn" -> selOn != FOTO_DEFAULT.selOn
    "selKind" -> selKind != FOTO_DEFAULT.selKind
    "selRange" -> selRange != FOTO_DEFAULT.selRange
    "selSoft" -> selSoft != FOTO_DEFAULT.selSoft
    "selEv" -> selEv != FOTO_DEFAULT.selEv
    "selWarmth" -> selWarmth != FOTO_DEFAULT.selWarmth
    "selTint" -> selTint != FOTO_DEFAULT.selTint
    "selHighlights" -> selHighlights != FOTO_DEFAULT.selHighlights
    "selShadows" -> selShadows != FOTO_DEFAULT.selShadows
    "selSaturation" -> selSaturation != FOTO_DEFAULT.selSaturation
    "selVibrance" -> selVibrance != FOTO_DEFAULT.selVibrance
    else -> false
}
fun FotufilmCfg.dirtyTabs(): Set<String> {
    val out = HashSet<String>()
    if (isDirty("filmId")) out.add("films")
    if (isDirty("mediumId")) out.add("media")
    if (isDirty("exposureEv") || isDirty("highlights") || isDirty("shadows") || isDirty("shadowDetail") || isDirty("highlightDetail") || isDirty("printCorrection") || isDirty("filmStrength") || isDirty("digitalRef")) out.add("tone")
    if (isDirty("filmFormat") || isDirty("geoRotate") || isDirty("geoFlipH") || isDirty("geoFlipV") || isDirty("geoStraighten") || isDirty("geoPerspV") || isDirty("geoPerspH")) out.add("tone")
    if (isDirty("wbKelvin") || isDirty("wbTint") || isDirty("sceneLight") || isDirty("sceneKelvin") ||
        isDirty("selOn") || isDirty("selKind") || isDirty("selRange") || isDirty("selSoft") ||
        isDirty("selEv") || isDirty("selWarmth") || isDirty("selTint") || isDirty("selHighlights") ||
        isDirty("selShadows") || isDirty("selSaturation") || isDirty("selVibrance")) out.add("colour")
    if (isDirty("saturation") || isDirty("vibrance") || isDirty("warmth") || isDirty("tint") || isDirty("couplers") ||
        isDirty("gradeLift") || isDirty("gradeGain") || isDirty("gradeEncoded") ||
        isDirty("gradeShadowsWarmth") || isDirty("gradeShadowsTint") || isDirty("gradeShadowsLevel") ||
        isDirty("gradeMidtonesWarmth") || isDirty("gradeMidtonesTint") || isDirty("gradeMidtonesLevel") ||
        isDirty("gradeHighlightsWarmth") || isDirty("gradeHighlightsTint") || isDirty("gradeHighlightsLevel") ||
        isDirty("blackPoint") || isDirty("whitePoint")) out.add("colour")
    if (isDirty("pushStops") || isDirty("preflash") || isDirty("expiredYears") || isDirty("bleach") || isDirty("localTone") || isDirty("scanNegative")) out.add("film")
    if (isDirty("scanContrast") || isDirty("scanLight") || isDirty("scanNeutralize") || isDirty("scanTrimLow") || isDirty("scanTrimHigh")) out.add("film")
    if (isDirty("grain") || isDirty("grainSize") || isDirty("filmGrain") || isDirty("grainColour") || isDirty("grainSoft") || isDirty("grainR") || isDirty("grainG") || isDirty("grainB") || isDirty("mottle")) out.add("grain")
    if (isDirty("halation") || isDirty("halationColour") || isDirty("couplerReach") || isDirty("couplerRG") || isDirty("couplerGB") || isDirty("couplerSelf")) out.add("halo")
    if (isDirty("fringe") || isDirty("fringeRadius") || isDirty("condenser") || isDirty("diffusionFamily") || isDirty("diffusionGrade") || isDirty("diffusionStrength") || isDirty("diffusionFocal") ||
        isDirty("shitsukanThreshold") || isDirty("shitsukanSoftness") || isDirty("shitsukanVeil") || isDirty("shitsukanHighlightStart") ||
        isDirty("shitsukanDesat") || isDirty("shitsukanBlackSuppress") || isDirty("shitsukanBloomGain") || isDirty("shitsukanRadius")) out.add("lens")
    if (isDirty("wrattenFilter")) out.add("lens")
    if (isDirty("printer") || isDirty("printerLamp") || isDirty("printerM") || isDirty("printerY") || isDirty("printerEv") || isDirty("printerR") || isDirty("printerG") || isDirty("printerB") || isDirty("printerPreflash") || isDirty("printLight") || isDirty("digitalRef")) out.add("paper")
    if (isDirty("vTemp") || isDirty("vTint") || isDirty("vExp") || isDirty("vCon") || isDirty("vBri") || isDirty("vSat") || isDirty("vHi") || isDirty("vSh") || isDirty("vBlk") || isDirty("vWht") || isDirty("vVig") || isDirty("vSharp") || isDirty("vTex")) out.add("view")
    if (isDirty("printFrame") || isDirty("printFrameGate") || isDirty("gaugeMm") || isDirty("pfCamera") || isDirty("pfFrames") || isDirty("pfFrameNo") || isDirty("pfMargin") || isDirty("pfFx") || isDirty("pfFy") || isDirty("edgeText") || isDirty("rebateOn") || isDirty("rebateFormat") || isDirty("rebateHoles") || isDirty("rebateCarrier") || isDirty("rebateFog") || isDirty("rebateLeaks") || isDirty("rebateFrameNo") || isDirty("rebateFNum") || isDirty("rebateCamSeed") || isDirty("rebateFrameSeed") || isDirty("dateOn") || isDirty("dateText") || isDirty("dateInk") || isDirty("datePlacement") || isDirty("dateCorner") || isDirty("dateStyle") || isDirty("dateSize") || isDirty("dateEv") || isDirty("dateInsetX") || isDirty("dateInsetY")) out.add("frame")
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
    onAutoAdjust: (() -> Unit)? = null,
    autoAdjustBusy: Boolean = false,
    autoAdjustNote: String? = null,
    ossState: OssState? = null,
    onOssState: ((OssState) -> Unit)? = null,
    onApplyOssPaper: ((ExternalPaper) -> Unit)? = null,
    libraryRev: Int = 0,
    onLibraryChange: (() -> Unit)? = null,
    onDepthBokehRefresh: (() -> Unit)? = null,
    jumpToLens: Int = 0,
    // [r171.9.102] 上游 2.4.1 / iOS 1.4.0 的漏光骰子与随机片边
    onShuffleLeak: (() -> Unit)? = null,
    onRestoreCameraLeak: (() -> Unit)? = null,
    canRestoreCameraLeak: Boolean = false,
    onShuffleEdge: (() -> Unit)? = null,
    /** [第3轮] 四页签接入时锁定到对应分组（0 胶片 / 1 调色 / 2 冲洗 / 3 出片），
     *  隐藏面板自带的主分类栏；null 保持原有独立页面行为。 */
    lockedGroup: Int? = null,
) {
    var tab by rememberSaveable { mutableStateOf("films") }
    var group by rememberSaveable { mutableIntStateOf(lockedGroup ?: (FP_GROUP_OF[tab] ?: 0)) }
    // tab 被别处改变（撤销/恢复/搜索跳转）时，主分类跟着走，不脱节。
    LaunchedEffect(tab) { if (lockedGroup == null) group = FP_GROUP_OF[tab] ?: group }
    LaunchedEffect(lockedGroup) {
        if (lockedGroup != null) {
            val gi = lockedGroup.coerceIn(FP_GROUPS.indices)
            group = gi
            val keys = FP_GROUPS[gi].second.map { it.first }
            if (tab !in keys) tab = keys.first()
        }
    }
    // 「开源组件」页的跳转按钮：切到引擎二的「镜头 · 柔光镜组」。
    LaunchedEffect(jumpToLens) {
        if (jumpToLens > 0) tab = "lens"
    }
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
    val panelCtx = androidx.compose.ui.platform.LocalContext.current
    val pushOpts = remember(cfg.filmId) {
        val l = ArrayList<Pair<String, String>>()
        l.add("0" to "不推拉")
        FotufilmEngine.pushStops(panelCtx, cfg.filmId).forEach { v ->
            if (kotlin.math.abs(v) > 1e-4f) {
                val s = String.format(java.util.Locale.US, "%.4g", v)
                val lbl = (if (kotlin.math.abs(v - kotlin.math.round(v)) < 1e-4f) String.format(java.util.Locale.US, "%+.0f", v) else String.format(java.util.Locale.US, "%+.1f", v)) + " 档"
                l.add(s to lbl)
            }
        }
        l
    }
    val scope = rememberCoroutineScope()
    val tabLabel = when (tab) { "films" -> "胶片"; "media" -> "介质"; "tone" -> "影调"; "colour" -> "色彩"; "view" -> "观看"; "oss" -> "开源"; "film" -> "冲洗"; "grain" -> "颗粒"; "halo" -> "光晕"; "lens" -> "镜头"; "paper" -> "相纸"; "frame" -> "边框"; "sptv" -> "水印"; else -> "" }
    Column(modifier.fillMaxWidth().fillMaxHeight()) {
        Row(
            Modifier.fillMaxWidth().padding(start = Fp.gutter, end = Fp.gutter, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(FotufilmEngine.mediumLabel(cfg.mediumId) + (stock?.kindMark()?.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "") + " · " + (if (available) "FotoFilm" else "未安装"), color = Dv.label3, fontSize = Fp.micro.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DvHistButton("撤销", canUndo) { onUndo() }
            DvHistButton("重做", canRedo, mirror = true) { onRedo() }
        }
        Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "已进入${tabLabel}页" })
        if (lockedGroup == null) {
            Box(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter)) {
                UnderlineTabs(
                    labels = listOf("胶片", "调色", "冲洗", "出片"),
                    index = group,
                    onSelect = { gi ->
                        group = gi
                        val keys = FP_GROUPS[gi].second.map { it.first }
                        if (tab !in keys) tab = keys.first()
                    },
                    reduceMotion = reduceMotion, numbered = false,
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = Fp.gutter, end = Fp.gutter, top = 2.dp, bottom = 4.dp)) {
            FpTabs(subTabs, tab, dirtyTabs, reduceMotion) { tab = it }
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
                "oss" -> "开源实验室：与「影调 · 开源实验室」及「更多 → 开源组件」实时同步。"
                "frame" -> "印刷边框与片边二选一，只生效一层。"
                "sptv" -> "广电新闻水印整层叠在成片上。"
                else -> ""
            }
            Text(note, color = Dv.label3, fontSize = Fp.micro.sp, lineHeight = 16.sp,
                modifier = Modifier.fillMaxWidth().padding(start = Fp.gutter, end = Fp.gutter, top = 10.dp, bottom = 4.dp))
        }
        // [第 9 轮 P0-1] 固定 header（状态行 / 四页签 / FpTabs / 说明行）与滚动视口物理分离；
        // clipToBounds 必须包在滚动容器外层，正文滚到视口顶边即停，绝不画进 header 像素区。
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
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
                        // ---- r171.9.60 自动影调 ----
                        SectionLabel("自动影调", 0)
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp)
                                .fpCard(RoundedCornerShape(Fp.rMd)).padding(Fp.cardPadH, Fp.cardPadV),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("自动影调", color = Dv.label1, fontSize = Fp.body.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    when {
                                        autoAdjustBusy -> "正在用小样拟合曝光、高光与阴影…"
                                        !autoAdjustNote.isNullOrEmpty() -> autoAdjustNote
                                        else -> "按当前胶片与介质把曝光 / 高光 / 阴影拟合进宽容度（一步可撤销）"
                                    },
                                    color = Dv.label3, fontSize = Fp.micro.sp, lineHeight = 15.sp,
                                )
                            }
                            if (onAutoAdjust != null) {
                                Spacer(Modifier.width(10.dp))
                                FpAction(if (autoAdjustBusy) "拟合中" else "自动", compact = true, enabled = !autoAdjustBusy) { onAutoAdjust() }
                            }
                        }
                        // ---- r171.9.60 几何（旋转 / 翻转 / 拉直 / 透视）----
                        SectionLabel("几何", 4)
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp)
                                .fpCard(RoundedCornerShape(Fp.rMd)).padding(Fp.cardPadH, Fp.cardPadV),
                            horizontalArrangement = Arrangement.spacedBy(Fp.cellGap),
                        ) {
                            val gRot = FotoFilmGeometry.normalizedRotation(cfg.geoRotate)
                            FpAction("旋转 ${if (gRot == 0) "90°" else "$gRot°"}", compact = true) {
                                setCfg(cfg.copy(geoRotate = FotoFilmGeometry.normalizedRotation(gRot + 90)))
                            }
                            FpAction("水平翻转", compact = true) {
                                setCfg(cfg.copy(geoFlipH = !cfg.geoFlipH))
                            }
                            FpAction("垂直翻转", compact = true) {
                                setCfg(cfg.copy(geoFlipV = !cfg.geoFlipV))
                            }
                            FpAction("复位", compact = true, enabled = !FotoFilmGeometry.isIdentity(cfg)) {
                                setCfg(cfg.copy(geoRotate = 0, geoFlipH = false, geoFlipV = false,
                                    geoStraighten = 0f, geoPerspV = 0f, geoPerspH = 0f))
                            }
                        }
                        FpParamBlock("拉直", "%+.1f°".format(cfg.geoStraighten), note="±10° 自动放大裁掉四角", dirty = cfg.isDirty("geoStraighten"), dotReadout = true) {
                            TickerSlider(cfg.geoStraighten, { setCfg(cfg.copy(geoStraighten = it)) }, onCommit, -10.0f..10.0f, 0.1f, 1.0f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("垂直透视", "%+.2f".format(cfg.geoPerspV), note="梯形校正 · 上窄下宽原本的样子", dirty = cfg.isDirty("geoPerspV"), dotReadout = true) {
                            TickerSlider(cfg.geoPerspV, { setCfg(cfg.copy(geoPerspV = it)) }, onCommit, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("水平透视", "%+.2f".format(cfg.geoPerspH), note="梯形校正 · 左右", dirty = cfg.isDirty("geoPerspH"), dotReadout = true) {
                            TickerSlider(cfg.geoPerspH, { setCfg(cfg.copy(geoPerspH = it)) }, onCommit, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                        }
                        // ---- r171.9.60 片幅格式（带比例缩略图）----
                        SectionLabel("片幅格式", 0)
                        FpFormatGrid(cfg.filmFormat) { fmt -> setCfg(cfg.copy(filmFormat = fmt)) }
                        SectionLabel("胶片强度", 1)
                        FpParamBlock("胶片强度", "%.2f".format(cfg.filmStrength), note="1 = 纯胶片，0 = 原片", dirty = cfg.isDirty("filmStrength"), dotReadout = true) {
                            TickerSlider(cfg.filmStrength, { setCfg(cfg.copy(filmStrength = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                        }
                        if (cfg.mediumId == "screen") {
                            FpChoiceGroup("数字参考风格", listOf("" to "自动色阶", "graded-print" to "分级印相", "reference-exposure" to "参考曝光"), cfg.digitalRef) { setCfg(cfg.copy(digitalRef = it)) }
                        }
                        SectionLabel("曲线", 3)
                        FpParamBlock("曝光", "%+.2f 档".format(cfg.exposureEv), note="底片受光量", dirty = cfg.isDirty("exposureEv"), dotReadout = true) {
                            TickerSlider(cfg.exposureEv, { setCfg(cfg.copy(exposureEv = it)) }, onCommit, -2.0f..2.0f, 0.05f, 0.5f, reduceMotion, 0.0f,
                                endLabels = "−2 档" to "+2 档")
                        }
                        FpParamBlock("高光", "%+.2f".format(cfg.highlights), note="往右收高光", dirty = cfg.isDirty("highlights"), dotReadout = true) {
                            TickerSlider(cfg.highlights, { setCfg(cfg.copy(highlights = it)) }, onCommit, -1.0f..1.0f, 0.05f, 0.5f, reduceMotion, 0.0f,
                                endLabels = "−1" to "+1")
                        }
                        FpParamBlock("阴影", "%+.2f".format(cfg.shadows), note="往右提阴影", dirty = cfg.isDirty("shadows"), dotReadout = true) {
                            TickerSlider(cfg.shadows, { setCfg(cfg.copy(shadows = it)) }, onCommit, -1.0f..1.0f, 0.05f, 0.5f, reduceMotion, 0.0f,
                                endLabels = "−1" to "+1")
                        }
                        if (cfg.mediumId == "screen") {
                            FpChoiceGroup("数字参考风格", listOf("" to "自动色阶", "graded-print" to "分级印相", "reference-exposure" to "参考曝光"), cfg.digitalRef) { setCfg(cfg.copy(digitalRef = it)) }
                        }
                        val advOpen_sec2 = sectionOpen.getOrPut("tone|印相（相纸）") { false }
                        FpAdvSection("印相（相纸）", 3, advOpen_sec2, { sectionOpen["tone|印相（相纸）"] = !advOpen_sec2 }) {
                            FpParamBlock("提暗部", "%.2f".format(cfg.shadowDetail), note="仅数字参考介质", dirty = cfg.isDirty("shadowDetail"), dotReadout = true) {
                                TickerSlider(cfg.shadowDetail, { setCfg(cfg.copy(shadowDetail = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("收高光", "%.2f".format(cfg.highlightDetail), note="仅数字参考介质", dirty = cfg.isDirty("highlightDetail"), dotReadout = true) {
                                TickerSlider(cfg.highlightDetail, { setCfg(cfg.copy(highlightDetail = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("印相校正", "%.2f".format(cfg.printCorrection), note="往右把偏色收到中性", dirty = cfg.isDirty("printCorrection"), dotReadout = true) {
                                TickerSlider(cfg.printCorrection, { setCfg(cfg.copy(printCorrection = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                            }
                            if (cfg.mediumId == "screen") {
                                FpChoiceGroup("数字参考风格", listOf("" to "自动色阶", "graded-print" to "分级印相", "reference-exposure" to "参考曝光"), cfg.digitalRef) { setCfg(cfg.copy(digitalRef = it)) }
                            }
                        }
                }
            if (tab == "colour") {
                        // ---- r171.9.60 白平衡（上游 whiteBalanceGains + 光源照度）----
                        SectionLabel("白平衡", 0)
                        // [r171.9.91] 范围交给刻度两端与 D65 锚点，note 只留一句中性说明
                        FpParamBlock("色温", "%.0f K".format(cfg.wbKelvin), note="6504 K 中性", dirty = cfg.isDirty("wbKelvin")) {
                            TickerSlider(cfg.wbKelvin, { setCfg(cfg.copy(wbKelvin = it)) }, onCommit, 2000.0f..12000.0f, 50.0f, 500.0f, reduceMotion, 6504.0f,
                                endLabels = "2000K" to "12000K", neutralMark = "D65")
                        }
                        FpParamBlock("色调", "%+.0f".format(cfg.wbTint), note="绿 / 品红偏移", dirty = cfg.isDirty("wbTint")) {
                            TickerSlider(cfg.wbTint, { setCfg(cfg.copy(wbTint = it)) }, onCommit, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f,
                                endLabels = "绿" to "品红")
                        }
                        FpChoiceGroup("光源照度", FotoFilmBalance.SCENE_CHOICES.map { it.first to it.second }, cfg.sceneLight) { setCfg(cfg.copy(sceneLight = it)) }
                        if (cfg.sceneLight == FotoFilmBalance.SCENE_CUSTOM) {
                            FpParamBlock("光源开尔文", "%.0f K".format(cfg.sceneKelvin), note="自定义光源色温", dirty = cfg.isDirty("sceneKelvin")) {
                                TickerSlider(cfg.sceneKelvin, { setCfg(cfg.copy(sceneKelvin = it)) }, onCommit, 2000.0f..12000.0f, 50.0f, 500.0f, reduceMotion, 5500.0f)
                            }
                        }
                        Text("光源照度：胶片按「片基原生」灯平衡，换成别的灯就模拟在这盏灯下拍的偏色；再把上面的色温调到该灯开尔文即可中和。",
                            color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                            modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp))
                        SectionLabel("基础", 4)
                        FpParamBlock("饱和度", "%.2f".format(cfg.saturation), note="1 是原样", dirty = cfg.isDirty("saturation")) {
                            TickerSlider(cfg.saturation, { setCfg(cfg.copy(saturation = it)) }, onCommit, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f,
                                endLabels = "0" to "2")
                        }
                        FpParamBlock("鲜艳度", "%+.2f".format(cfg.vibrance), note="只动低饱和", dirty = cfg.isDirty("vibrance")) {
                            TickerSlider(cfg.vibrance, { setCfg(cfg.copy(vibrance = it)) }, onCommit, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f,
                                endLabels = "−1" to "+1")
                        }
                        FpParamBlock("色温", "%+.2f".format(cfg.warmth), note="冷暖细调", dirty = cfg.isDirty("warmth")) {
                            TickerSlider(cfg.warmth, { setCfg(cfg.copy(warmth = it)) }, onCommit, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f,
                                endLabels = "冷" to "暖")
                        }
                        FpParamBlock("色调", "%+.2f".format(cfg.tint), note="绿 / 品红细调", dirty = cfg.isDirty("tint")) {
                            TickerSlider(cfg.tint, { setCfg(cfg.copy(tint = it)) }, onCommit, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f,
                                endLabels = "绿" to "品红")
                        }
                        // ---- r171.9.60 局部选区 ----
                        SectionLabel("局部选区", 0)
                        ToggleRow("局部选区", "按颜色或亮度选中一块区域，单独用一套显影参数", cfg.selOn, { setCfg(cfg.copy(selOn = it)) })
                        if (cfg.selOn) {
                            FpChoiceGroup("选区依据", listOf(FotoFilmSelective.KIND_COLOUR to "颜色", FotoFilmSelective.KIND_LIGHT to "亮度"), cfg.selKind) { setCfg(cfg.copy(selKind = it)) }
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp)
                                    .fpCard(RoundedCornerShape(Fp.rMd)).padding(Fp.cardPadH, Fp.cardPadV),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("选区样点", color = Dv.label1, fontSize = Fp.body.sp, fontWeight = FontWeight.Medium)
                                    Spacer(Modifier.height(2.dp))
                                    Text("在照片上轻点取点 · 也可以先取中心的默认点", color = Dv.label3, fontSize = Fp.micro.sp, lineHeight = 15.sp)
                                }
                                DotReadout("%.0f%%, %.0f%%".format(java.util.Locale.US, cfg.selU * 100f, cfg.selV * 100f))
                            }
                            val selDiff = FotoFilmSelective.differsFromMain(cfg)
                            if (!selDiff) {
                                Text("选区参数目前与主参数完全一致，还看不出效果 —— 调下面任意一项即可生效。",
                                    color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                                    modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp))
                            }
                            FpParamBlock("选区范围", "%.2f".format(cfg.selRange), note="越大选进来的越多", dirty = cfg.isDirty("selRange")) {
                                TickerSlider(cfg.selRange, { setCfg(cfg.copy(selRange = it)) }, onCommit, 0.05f..1.5f, 0.01f, 0.1f, reduceMotion, 0.25f)
                            }
                            FpParamBlock("边缘柔和", "%.2f".format(cfg.selSoft), note="0 硬边 · 1 最软", dirty = cfg.isDirty("selSoft")) {
                                TickerSlider(cfg.selSoft, { setCfg(cfg.copy(selSoft = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.5f)
                            }
                            FpParamBlock("选区曝光", "%+.2f 档".format(cfg.selEv), note="选区里的曝光", dirty = cfg.isDirty("selEv")) {
                                TickerSlider(cfg.selEv, { setCfg(cfg.copy(selEv = it)) }, onCommit, -2.0f..2.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("选区冷暖", "%+.2f".format(cfg.selWarmth), note="选区里的色温", dirty = cfg.isDirty("selWarmth")) {
                                TickerSlider(cfg.selWarmth, { setCfg(cfg.copy(selWarmth = it)) }, onCommit, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("选区色调", "%+.2f".format(cfg.selTint), note="选区里的品绿", dirty = cfg.isDirty("selTint")) {
                                TickerSlider(cfg.selTint, { setCfg(cfg.copy(selTint = it)) }, onCommit, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("选区高光", "%+.2f".format(cfg.selHighlights), note="选区里的高光", dirty = cfg.isDirty("selHighlights")) {
                                TickerSlider(cfg.selHighlights, { setCfg(cfg.copy(selHighlights = it)) }, onCommit, -1.0f..1.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("选区阴影", "%+.2f".format(cfg.selShadows), note="选区里的阴影", dirty = cfg.isDirty("selShadows")) {
                                TickerSlider(cfg.selShadows, { setCfg(cfg.copy(selShadows = it)) }, onCommit, -1.0f..1.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("选区饱和度", "%.2f".format(cfg.selSaturation), note="1 原样", dirty = cfg.isDirty("selSaturation")) {
                                TickerSlider(cfg.selSaturation, { setCfg(cfg.copy(selSaturation = it)) }, onCommit, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                            }
                            FpParamBlock("选区鲜艳度", "%+.2f".format(cfg.selVibrance), note="只动低饱和", dirty = cfg.isDirty("selVibrance")) {
                                TickerSlider(cfg.selVibrance, { setCfg(cfg.copy(selVibrance = it)) }, onCommit, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                            }
                        }
                        SectionLabel("分级调色板", 0)
                        FpGradeDeck(cfg, setCfg, onCommit)
                        FpParamBlock("黑点", "%.2f".format(cfg.blackPoint), note="输出色阶 · 把黑抬成灰", dirty = cfg.isDirty("blackPoint")) {
                            TickerSlider(cfg.blackPoint, { setCfg(cfg.copy(blackPoint = it)) }, onCommit, 0.0f..0.5f, 0.01f, 0.1f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("白点", "%.2f".format(cfg.whitePoint), note="输出色阶 · 压白留高光", dirty = cfg.isDirty("whitePoint")) {
                            TickerSlider(cfg.whitePoint, { setCfg(cfg.copy(whitePoint = it)) }, onCommit, 0.5f..1.0f, 0.01f, 0.1f, reduceMotion, 1.0f)
                        }
                        ToggleRow("编码分级", "关 = 线性光；开 = 编码信号（调色台方式）", cfg.gradeEncoded, { setCfg(cfg.copy(gradeEncoded = it)) })
                        val advOpen_sec1 = sectionOpen.getOrPut("colour|乳剂") { false }
                        FpAdvSection("乳剂", 1, advOpen_sec1, { sectionOpen["colour|乳剂"] = !advOpen_sec1 }) {
                            FpParamBlock("层间抑制", "%.2f".format(cfg.couplers), note="乳剂层串扰", dirty = cfg.isDirty("couplers")) {
                                TickerSlider(cfg.couplers, { setCfg(cfg.copy(couplers = it)) }, onCommit, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                            }
                        }
                }
            if (tab == "film") {
                        SectionLabel("扫描底片工作流", 2)
                            ToggleRow("扫描负片", "导入负片扫描 → 自动片基/端点倒相", cfg.scanNegative, { setCfg(cfg.copy(scanNegative = it)) })
                        if (cfg.scanNegative) {
                            Text("当前为扫描底片：按 Lin–Tretter 端点法自动倒相（默认中央 80% 每通道 5%/95%），跳过胶片显影；柔光镜、边框、日期与 SPTV 仍会叠加。",
                                color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp))
                            FpParamBlock("扫描对比度", "%.2f".format(cfg.scanContrast), note="倒相后的反差（0.60 默认）", dirty = cfg.isDirty("scanContrast")) {
                                TickerSlider(cfg.scanContrast, { setCfg(cfg.copy(scanContrast = it)) }, onCommit, 0.1f..1.5f, 0.05f, 0.25f, reduceMotion, 0.6f)
                            }
                            FpChoiceGroup("扫描光源", FotoFilmNegativeScan.LIGHTS.map { it.first to it.second }, cfg.scanLight, columns = 2) { setCfg(cfg.copy(scanLight = it)) }
                            FpParamBlock("中和色罩", "%.2f".format(cfg.scanNeutralize), note="按灰世界把剩余偏色拉回中性", dirty = cfg.isDirty("scanNeutralize")) {
                                TickerSlider(cfg.scanNeutralize, { setCfg(cfg.copy(scanNeutralize = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("暗部余量", "%.2f".format(cfg.scanTrimLow), note="抬高黑点取样百分位（0 = 5%）", dirty = cfg.isDirty("scanTrimLow")) {
                                TickerSlider(cfg.scanTrimLow, { setCfg(cfg.copy(scanTrimLow = it)) }, onCommit, 0.0f..0.45f, 0.01f, 0.1f, reduceMotion, 0.0f)
                            }
                            FpParamBlock("高光余量", "%.2f".format(cfg.scanTrimHigh), note="压白点取样百分位（0 = 95%）", dirty = cfg.isDirty("scanTrimHigh")) {
                                TickerSlider(cfg.scanTrimHigh, { setCfg(cfg.copy(scanTrimHigh = it)) }, onCommit, 0.0f..0.45f, 0.01f, 0.1f, reduceMotion, 0.0f)
                            }
                        }
                        SectionLabel("推拉显影", 3)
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
                            ToggleRow("目标色调", "按区域分配影调", cfg.localTone, { setCfg(cfg.copy(localTone = it)) })
                }
            if (tab == "grain") {
                        SectionLabel("总量", 2)
                        FpParamBlock("颗粒强度", "%.2f".format(cfg.grain), note="总量", dirty = cfg.isDirty("grain")) {
                            TickerSlider(cfg.grain, { setCfg(cfg.copy(grain = it)) }, onCommit, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                        }
                        FpParamBlock("颗粒大小", "%.2f".format(cfg.grainSize), note="团块粗细", dirty = cfg.isDirty("grainSize")) {
                            TickerSlider(cfg.grainSize, { setCfg(cfg.copy(grainSize = it)) }, onCommit, 0.5f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                        }
                            ToggleRow("真胶片颗粒", "开后三层分量生效", cfg.filmGrain, { setCfg(cfg.copy(filmGrain = it)) })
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
                        FpParamBlock("光晕颜色", "%.2f".format(cfg.halationColour), note="0 中性，往右偏红", dirty = cfg.isDirty("halationColour")) {
                            TickerSlider(cfg.halationColour, { setCfg(cfg.copy(halationColour = it)) }, onCommit, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                        }
                        SectionLabel("乳剂层扩散", 4)
                        FpParamBlock("层间扩散", "%.2f".format(cfg.couplerReach), note="1 中性，越大跨层越远", dirty = cfg.isDirty("couplerReach")) {
                            TickerSlider(cfg.couplerReach, { setCfg(cfg.copy(couplerReach = it)) }, onCommit, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                        }
                        FpParamBlock("红–绿扩散", "%.2f".format(cfg.couplerRG), note="红层向绿层渗", dirty = cfg.isDirty("couplerRG")) {
                            TickerSlider(cfg.couplerRG, { setCfg(cfg.copy(couplerRG = it)) }, onCommit, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                        }
                        FpParamBlock("绿–蓝扩散", "%.2f".format(cfg.couplerGB), note="绿层向蓝层渗", dirty = cfg.isDirty("couplerGB")) {
                            TickerSlider(cfg.couplerGB, { setCfg(cfg.copy(couplerGB = it)) }, onCommit, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                        }
                        FpParamBlock("边缘对比", "%.2f".format(cfg.couplerSelf), note="1 中性，越高线条越硬", dirty = cfg.isDirty("couplerSelf")) {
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
                            ToggleRow("聚光放大机", "聚光对比更硬", cfg.condenser, { setCfg(cfg.copy(condenser = it)) })
                        // ---- r171.9.60 Wratten 吸收滤镜 ----
                        SectionLabel("Wratten 滤镜", 0)
                        FpChoiceGroup("滤镜", listOf("none" to "无") + FotoFilmBalance.FILTERS.map { it.id to it.label }, cfg.wrattenFilter, columns = 4) { setCfg(cfg.copy(wrattenFilter = it)) }
                        val wt = FotoFilmBalance.filter(cfg.wrattenFilter)
                        if (wt != null) {
                            Text("${wt.label} · ${wt.note}（物理光谱矩阵，已含测光补偿）", color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp))
                        }
                        SectionLabel("柔光镜组", 4)
                        val diffFamilies = FotoFilmDiffusion.families.filter { it.id != "shitsukan" || FotoFilmDiffusion.shitsukanAllowed }
                        FpChoiceGroup("类型", diffFamilies.map { it.id to it.label }, cfg.diffusionFamily, columns = 2) { setCfg(cfg.copy(diffusionFamily = it)) }
                        val diffFam = FotoFilmDiffusion.family(cfg.diffusionFamily)
                        if (diffFam.id != "none") {
                            Text(diffFam.note, color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp))
                            FpChoiceGroup("档位", FotoFilmDiffusion.grades.map { "%.2f".format(java.util.Locale.US, it.first) to it.second },
                                "%.2f".format(java.util.Locale.US, cfg.diffusionGrade), columns = 5) { setCfg(cfg.copy(diffusionGrade = it.toFloat())) }
                            FpParamBlock("强度", "%.2f".format(cfg.diffusionStrength), note="总强度倍率", dirty = cfg.isDirty("diffusionStrength")) {
                                TickerSlider(cfg.diffusionStrength, { setCfg(cfg.copy(diffusionStrength = it)) }, onCommit, 0.0f..2.0f, 0.05f, 0.25f, reduceMotion, 1.0f)
                            }
                            FpParamBlock("焦距", "%.0f mm".format(cfg.diffusionFocal), note="光晕尺度随焦距", dirty = cfg.isDirty("diffusionFocal")) {
                                TickerSlider(cfg.diffusionFocal, { setCfg(cfg.copy(diffusionFocal = it)) }, onCommit, 24.0f..135.0f, 1.0f, 10.0f, reduceMotion, 50.0f)
                            }
                            if (diffFam.id == "shitsukan") {
                                Text("Shitsukan 配方 · 4-tap Bloom + HighlightExtract + ProMistVeil（MIT）",
                                    color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                                    modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp))
                                FpParamBlock("高光阈值", "%.2f".format(cfg.shitsukanThreshold), note="HighlightExtract 软阈值", dirty = cfg.isDirty("shitsukanThreshold")) {
                                    TickerSlider(cfg.shitsukanThreshold, { setCfg(cfg.copy(shitsukanThreshold = it)) }, onCommit, 0.0f..2.0f, 0.01f, 0.2f, reduceMotion, 0.70f)
                                }
                                FpParamBlock("阈值柔度", "%.3f".format(cfg.shitsukanSoftness), note="软过渡宽度", dirty = cfg.isDirty("shitsukanSoftness")) {
                                    TickerSlider(cfg.shitsukanSoftness, { setCfg(cfg.copy(shitsukanSoftness = it)) }, onCommit, 0.001f..1.0f, 0.001f, 0.02f, reduceMotion, 0.20f)
                                }
                                FpParamBlock("四级光晕", "%.2f×".format(cfg.shitsukanBloomGain), note="4-tap 增益 0.50/0.35/0.20/0.10", dirty = cfg.isDirty("shitsukanBloomGain")) {
                                    TickerSlider(cfg.shitsukanBloomGain, { setCfg(cfg.copy(shitsukanBloomGain = it)) }, onCommit, 0.0f..4.0f, 0.01f, 0.5f, reduceMotion, 1.00f)
                                }
                                FpParamBlock("光晕半径", "%.2f×".format(cfg.shitsukanRadius), note="1:2:4:8 几何半径", dirty = cfg.isDirty("shitsukanRadius")) {
                                    TickerSlider(cfg.shitsukanRadius, { setCfg(cfg.copy(shitsukanRadius = it)) }, onCommit, 0.4f..3.0f, 0.05f, 0.5f, reduceMotion, 1.00f)
                                }
                                FpParamBlock("薄雾", "%.3f".format(cfg.shitsukanVeil), note="ProMistVeil 低频柔化", dirty = cfg.isDirty("shitsukanVeil")) {
                                    TickerSlider(cfg.shitsukanVeil, { setCfg(cfg.copy(shitsukanVeil = it)) }, onCommit, 0.0f..0.5f, 0.001f, 0.01f, reduceMotion, 0.08f)
                                }
                                FpParamBlock("高光起点", "%.2f".format(cfg.shitsukanHighlightStart), note="ProMistVeil 高光去饱和起点", dirty = cfg.isDirty("shitsukanHighlightStart")) {
                                    TickerSlider(cfg.shitsukanHighlightStart, { setCfg(cfg.copy(shitsukanHighlightStart = it)) }, onCommit, 0.0f..2.0f, 0.01f, 0.2f, reduceMotion, 0.65f)
                                }
                                FpParamBlock("黑位抑制", "%.2f".format(cfg.shitsukanBlackSuppress), note="0.8–0.9 黑柔 · 0.3–0.5 白柔", dirty = cfg.isDirty("shitsukanBlackSuppress")) {
                                    TickerSlider(cfg.shitsukanBlackSuppress, { setCfg(cfg.copy(shitsukanBlackSuppress = it)) }, onCommit, 0.0f..1.0f, 0.01f, 0.25f, reduceMotion, 0.80f)
                                }
                                FpParamBlock("高光去饱和", "%.2f".format(cfg.shitsukanDesat), note="ProMistVeil 高光去饱和", dirty = cfg.isDirty("shitsukanDesat")) {
                                    TickerSlider(cfg.shitsukanDesat, { setCfg(cfg.copy(shitsukanDesat = it)) }, onCommit, 0.0f..1.0f, 0.01f, 0.25f, reduceMotion, 0.35f)
                                }
                            }
                        }
                }
            if (tab == "paper") {
                            ToggleRow("光学印片机", "开后灯温滤镜生效", cfg.printer, { setCfg(cfg.copy(printer = it)) })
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
                            ToggleRow("片边（引擎一材料）", "135/120 片边专用", cfg.rebateOn, { setCfg(cfg.copy(rebateOn = it)) })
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
                            // [r171.9.102] 与引擎一「调校」同源的骰子：两套引擎一起掷。
                            Row(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("漏光骰子", color = Dv.label1, fontSize = Fp.body.sp)
                                    Text("换一个漏光位置与形态，不动片边", color = Dv.label3, fontSize = Fp.micro.sp)
                                }
                                FpAction("掷骰子", compact = true) { onShuffleLeak?.invoke() }
                                Spacer(Modifier.width(6.dp))
                                FpAction("相机自带", compact = true, enabled = canRestoreCameraLeak) { onRestoreCameraLeak?.invoke() }
                            }
                            Row(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("随机片边", color = Dv.label1, fontSize = Fp.body.sp)
                                    Text("换一卷新片基：片边纹理与帧号一起重排", color = Dv.label3, fontSize = Fp.micro.sp)
                                }
                                FpAction("重掷", compact = true) { onShuffleEdge?.invoke() }
                            }
                            FpSectionHead("片边规格 · 135/120", 10)
                            FpChoiceGroup("135 系列", listOf("135" to "135 · 36×24", "135_half" to "135 半格", "135_xpan" to "135 · XPan"), cfg.rebateFormat) { setCfg(cfg.copy(rebateFormat = it)) }
                            FpChoiceGroup("120 系列", listOf("120_645" to "120 · 6×4.5", "120_6x6" to "120 · 6×6", "120_6x7" to "120 · 6×7", "120_6x8" to "120 · 6×8", "120_6x9" to "120 · 6×9", "120_6x12" to "120 · 6×12", "120_6x17" to "120 · 6×17"), cfg.rebateFormat) { setCfg(cfg.copy(rebateFormat = it)) }
                            FpChoiceGroup("片夹", listOf("none" to "无片夹", "black" to "黑色片夹", "open" to "开放"), cfg.rebateCarrier) { setCfg(cfg.copy(rebateCarrier = it)) }
                        }
                        SectionLabel("印刷边框", 0)
                        FpPrintFrameGroup("不印边框", listOf("none" to "不印边框"), cfg.printFrame, cfg.printFrameGate in listOf("135", "120_6x6", "super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide"), false) { k ->
                            if (k in listOf("film", "film-positive", "emulsion") && cfg.printFrameGate !in listOf("135", "120_6x6", "super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide")) note("需印刷片门 · 135 / 120 / Super35 / 16mm / Super8 / 4×5 / Instax Mini / Instax Square / Instax Wide", goSetting = true)
                            else setCfg(cfg.copy(printFrame = k))
                        }
                        FpPrintFrameGroup("胶片 / 乳剂边", listOf("film" to "胶片边 · 底片", "film-positive" to "胶片边 · 正像", "emulsion" to "乳剂边 · 片门外", "slide-mount" to "幻灯卡纸 2×2"), cfg.printFrame, cfg.printFrameGate in listOf("135", "120_6x6", "super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide"), true) { k ->
                            if (k in listOf("film", "film-positive", "emulsion") && cfg.printFrameGate !in listOf("135", "120_6x6", "super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide")) note("需印刷片门 · 135 / 120 / Super35 / 16mm / Super8 / 4×5 / Instax Mini / Instax Square / Instax Wide", goSetting = true)
                            else setCfg(cfg.copy(printFrame = k))
                        }
                        FpPrintFrameGroup("相纸与留白", listOf("paper-4x6" to "相纸 4×6", "paper-5x7" to "相纸 5×7", "paper-8x10" to "相纸 8×10", "paper-5x5" to "相纸 5×5", "white-mount" to "白色留白", "black-mount" to "黑色留白", "carrier" to "片夹边 · 暗房"), cfg.printFrame, cfg.printFrameGate in listOf("135", "120_6x6", "super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide"), false) { k ->
                            if (k in listOf("film", "film-positive", "emulsion") && cfg.printFrameGate !in listOf("135", "120_6x6", "super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide")) note("需印刷片门 · 135 / 120 / Super35 / 16mm / Super8 / 4×5 / Instax Mini / Instax Square / Instax Wide", goSetting = true)
                            else setCfg(cfg.copy(printFrame = k))
                        }
                        FpPrintFrameGroup("社交画布", listOf("social-square" to "方形画布 1:1", "social-portrait" to "竖版 4:5", "social-story" to "故事 9:16"), cfg.printFrame, cfg.printFrameGate in listOf("135", "120_6x6", "super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide"), false) { k ->
                            if (k in listOf("film", "film-positive", "emulsion") && cfg.printFrameGate !in listOf("135", "120_6x6", "super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide")) note("需印刷片门 · 135 / 120 / Super35 / 16mm / Super8 / 4×5 / Instax Mini / Instax Square / Instax Wide", goSetting = true)
                            else setCfg(cfg.copy(printFrame = k))
                        }
                        SectionLabel("片框规格（印刷胶片边用）", 0)
                        FpSectionHead("印刷胶片边 · 片门", 9)
                        FpChoiceGroup("135 / 120", listOf("135" to "135 · 36×24", "120_6x6" to "120 · 6×6"), cfg.printFrameGate) { setCfg(cfg.copy(printFrameGate = it)) }
                        FpChoiceGroup("电影片门", listOf("super35" to "Super 35", "16mm" to "16 mm", "super8" to "Super 8"), cfg.printFrameGate) { setCfg(cfg.copy(printFrameGate = it)) }
                        FpChoiceGroup("大片幅", listOf("4x5" to "4×5"), cfg.printFrameGate) { setCfg(cfg.copy(printFrameGate = it)) }
                        FpChoiceGroup("一次成像", listOf("instax-mini" to "Instax Mini", "instax-square" to "Instax Square", "instax-wide" to "Instax Wide"), cfg.printFrameGate) { setCfg(cfg.copy(printFrameGate = it)) }
                        val advOpen_sec4 = sectionOpen.getOrPut("frame|相机与帧数") { false }
                        FpAdvSection("相机与帧数", 0, advOpen_sec4, { sectionOpen["frame|相机与帧数"] = !advOpen_sec4 }) {
                            FpChoiceGroup("相机", listOf("panoramic" to "135 / 全景相机", "mediumFormatBack" to "中画幅后背"), cfg.pfCamera) { setCfg(cfg.copy(pfCamera = it)) }
                        }
                        SectionLabel("纸边与取景", 3)
                        FpParamBlock("边框宽度", "%.2f×".format(cfg.pfMargin), note="边宽倍率（相纸留白/卡纸，0–3×）", dirty = cfg.isDirty("pfMargin")) {
                            TickerSlider(cfg.pfMargin, { setCfg(cfg.copy(pfMargin = it)) }, onCommit, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                        }
                        FpParamBlock("取景 左右", "%+.2f".format(cfg.pfFx), note="片门内左右移", dirty = cfg.isDirty("pfFx")) {
                            TickerSlider(cfg.pfFx, { setCfg(cfg.copy(pfFx = it)) }, onCommit, -1.0f..1.0f, 0.01f, 0.1f, reduceMotion, 0.0f)
                        }
                        FpParamBlock("取景 上下", "%+.2f".format(cfg.pfFy), note="片门内上下移", dirty = cfg.isDirty("pfFy")) {
                            TickerSlider(cfg.pfFy, { setCfg(cfg.copy(pfFy = it)) }, onCommit, -1.0f..1.0f, 0.01f, 0.1f, reduceMotion, 0.0f)
                        }
                        SectionLabel("厂印与格号", 1)
                        FpParamBlock("印刷格号", "%.0f".format(cfg.pfFrameNo), note="片边厂印与 DX 码", dirty = cfg.isDirty("pfFrameNo")) {
                            TickerSlider(cfg.pfFrameNo, { setCfg(cfg.copy(pfFrameNo = it)) }, onCommit, 0.0f..38.0f, 1.0f, 5.0f, reduceMotion, 1.0f)
                        }
                        val advOpen_sec7 = sectionOpen.getOrPut("frame|片幅尺度") { false }
                        FpAdvSection("片幅尺度", 0, advOpen_sec7, { sectionOpen["frame|片幅尺度"] = !advOpen_sec7 }) {
                            FpChoiceGroup("片幅尺度", listOf("0" to "不指定", "24.13" to "135 · 24.1 mm", "56" to "120 · 56 mm", "120" to "4×5 · 120 mm"), if (cfg.gaugeMm <= 0f) "0" else "%.2f".format(cfg.gaugeMm)) { setCfg(cfg.copy(gaugeMm = it.toFloat())) }
                        }
                            ToggleRow("厂印文字", "仅官方表内文字", cfg.edgeText, { setCfg(cfg.copy(edgeText = it)) })
                            ToggleRow("日期水印", "有片边印片上，无则印角", cfg.dateOn, { setCfg(cfg.copy(dateOn = it)) })
                        val depOpen_sec10 = sectionOpen.getOrPut("frame|日期水印 · 文字与版式") { false }
                        FpDepSection("日期水印 · 文字与版式", "日期水印", 0, cfg.dateOn, depOpen_sec10, flashGate == "dateOn",
                            onExpand = { sectionOpen["frame|日期水印 · 文字与版式"] = !depOpen_sec10 },
                            onEnable = { setCfg(cfg.copy(dateOn = true)); flashGate = "dateOn"; sectionOpen["frame|日期水印 · 文字与版式"] = true },
                            onDisabledTap = { note("「日期位置」需要日期水印，先到本页顶部开启", goSetting = true) }
                        ) {
                            FpChoiceGroup("日期位置", listOf("frame" to "画面内", "rebate" to "片边"), cfg.datePlacement) { setCfg(cfg.copy(datePlacement = it)) }
                            FpChoiceGroup("日期角位", listOf("br" to "右下", "bl" to "左下", "tr" to "右上", "tl" to "左上"), cfg.dateCorner) { setCfg(cfg.copy(dateCorner = it)) }
                            FpChoiceGroup("日期样式", listOf("lcd" to "LCD 七段", "dots" to "点阵 dots", "data" to "拍摄数据 data"), cfg.dateStyle) { setCfg(cfg.copy(dateStyle = it)) }
                            FpChoiceGroup("日期颜色", listOf("amber" to "琥珀", "white" to "白", "red" to "红", "green" to "绿"), cfg.dateInk) { setCfg(cfg.copy(dateInk = it)) }
                            DvTextRow("日期文字", cfg.dateText, "留空 = 自动取拍摄日或今天") { setCfg(cfg.copy(dateText = it)) }
                        }
                        val depOpen_sec11 = sectionOpen.getOrPut("frame|日期水印 · 字高与内边距") { false }
                        FpDepSection("日期水印 · 字高与内边距", "日期水印", 3, cfg.dateOn, depOpen_sec11, flashGate == "dateOn",
                            onExpand = { sectionOpen["frame|日期水印 · 字高与内边距"] = !depOpen_sec11 },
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
                            ToggleRow("SPTV 趣味水印", "广电水印整层", cfg.sptvOn, { setCfg(cfg.copy(sptvOn = it)) })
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
                            ToggleRow("台标 SPTV", "手绘双线台标", cfg.sptvBug, { setCfg(cfg.copy(sptvBug = it)) })
                            ToggleRow("直播角标", "蓝红直播胶囊", cfg.sptvLive, { setCfg(cfg.copy(sptvLive = it)) })
                            ToggleRow("底部新闻条", "栏目标题跑马灯", cfg.sptvBar, { setCfg(cfg.copy(sptvBar = it)) })
                            ToggleRow("广电质感融合", "底栏轻微柔化", cfg.sptvBroadcast, { setCfg(cfg.copy(sptvBroadcast = it)) })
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
                if (tab == "oss" && ossState != null && onOssState != null) {
                    // [r171.9.100] 引擎二的开源控制面板：与引擎一「影调 · 开源实验室」、
                    // 「更多 → 开源组件」共用同一份状态，Shitsukan 8 项参数直接写进 FotufilmCfg。
                    OssPanelBlocks(
                        st = ossState,
                        onState = onOssState,
                        fotuCfg = cfg,
                        onFotuCfg = setCfg,
                        onApplyPaper = { p -> onApplyOssPaper?.invoke(p) },
                        status = ::note,
                        modifier = Modifier.padding(horizontal = Fp.gutter),
                        compact = true,
                        libraryRev = libraryRev,
                        onLibraryChange = onLibraryChange,
                        onDepthBokehRefresh = onDepthBokehRefresh,
                    )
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
    "调色" to listOf("tone" to "影调", "colour" to "色彩", "view" to "观看", "oss" to "开源"),
    "冲洗" to listOf("film" to "冲洗", "grain" to "颗粒", "halo" to "光晕", "lens" to "镜头"),
    "出片" to listOf("paper" to "相纸", "frame" to "边框", "sptv" to "水印"),
)
private val FP_GROUP_OF = mapOf(
    "films" to 0, "media" to 0, "tone" to 1, "colour" to 1, "view" to 1, "oss" to 1, "film" to 2, "grain" to 2, "halo" to 2, "lens" to 2, "paper" to 3, "frame" to 3, "sptv" to 3
)


// ============================================================================
// Fp —— FotoFilm 面板专用 token（r171.9.57 精修版）
// 字号全集 {11,12,14,26}；圆角 {8,12,100}；4/8pt 栅格；
// 三态封顶（静 / 选 / 已改动）；accent 只做块，accentText 才做字。
//
// 精修原则：把「字 + 刻度线」的裸排版收进一张张发丝描边卡片里 ——
//   · 分组标题 = 铜橙刻线 + 衬线组名 + 一条铺到右缘的发丝线 + 等宽计数；
//   · 二级页签 = 一条凹槽 + 选中格的琥珀淡底胶囊（可点，带 dirty 点）；
//   · 参数 = 一张卡：标题 / 说明 / 等宽读数三件，下面接滑杆（游标在卡内对齐）；
//   · 选择组 / 开关 / 文本框同样入卡，未选是幽灵描边，选中是琥珀淡底 + 琥珀描边。
// 没有阴影、没有渐变洗底；分层只靠底色差 + 1dp 发丝边，明暗两套主题同一套语义。
// ============================================================================
private object Fp {
    val micro = Dv.Type.micro       // 11f：弱提示 / 分组计数
    val label = Dv.Type.label       // 12f：说明 / 提示条
    val body = Dv.Type.body         // 14f：参数名 / 读数
    val page = Dv.Type.page         // 26f：片名

    // [v2.9 §2/§7] 子页面统一「下半仓」平底语言：无 12dp 卡片、无橙色填充/描边
    val rSm = 3.dp
    val rMd = 4.dp
    val rChip = 3.dp

    val gutter = 16.dp
    val tabH = 48.dp
    val tabGap = 8.dp
    val cellGap = 8.dp
    val groupTop = 20.dp
    val groupBottom = 6.dp
    val cardPadH = 14.dp
    val cardPadV = 10.dp
    val subTabH = 38.dp

    val groupRule: Color get() = Dv.track.copy(alpha = 0.55f)
    val track: Color get() = Dv.track

    val accentText: Color get() = Dv.accentText
    val selectedFill: Color get() = Dv.panelTop
    val selectedEdge: Color get() = Dv.track
    val idleEdge: Color get() = Dv.track.copy(alpha = 0.45f)
    val disabledInk: Color get() = Dv.label3.copy(alpha = 0.5f)
    val raisedCard: Color get() = Color.Transparent
    val cardEdge: Color get() = Dv.track.copy(alpha = 0.55f)
    val well: Color get() = Color.Transparent
    val wellEdge: Color get() = Dv.track.copy(alpha = 0.55f)

    val dirtyDot = 4.dp
}

/**
 * 三段式调色板（对应上游桌面版 Grade 面板的调色盘）。
 *
 * 一张卡里三层：
 *   ① 三档切换（阴影 / 中间调 / 高光）—— 未中性的档带琥珀点；
 *   ② 色盘：横轴冷暖、纵轴绿品，冷蓝到暖橙的洗色 + 绿到品红的洗色，11×9 点阵与中心
 *      十字准星；白珠拖动定位，中心带 ±0.06 死区，轻点即跳（不迟滞）；
 *      「回中」只归零当前档；
 *   ③ 明暗胶囊：当前档的专属渐变（阴影黑→灰 / 中间调黑→中灰→浅灰 / 高光灰→白），
 *      中位一根竖线，白珠拖动定本档明暗（±1 = ±100）。
 *
 * 全部写入 [FotufilmCfg] 的九个 grade 字段；真正的 lift/gain/invGamma 由
 * [FotoFilmGrade] 按上游公式打包后交给宿主核槽。
 */
@Composable
private fun FpGradeDeck(
    cfg: FotufilmCfg,
    setCfg: (FotufilmCfg) -> Unit,
    onCommit: () -> Unit,
) {
    var band by rememberSaveable { mutableIntStateOf(0) }
    val ctx = LocalContext.current
    val latestCfg by rememberUpdatedState(cfg)
    val latestSet by rememberUpdatedState(setCfg)
    val names = listOf("阴影", "中间调", "高光")
    val hints = listOf("暗部底色", "中灰反差", "亮部染色")
    val grounds = listOf(Color(0xFF111112), Color(0xFF1E1E20), Color(0xFF303032))
    val washes = floatArrayOf(0.78f, 0.70f, 0.60f)
    val caps = listOf(
        listOf(Color(0xFF000000), Color(0xFF616161)),
        listOf(Color(0xFF1F1F1F), Color(0xFF737373), Color(0xFFC7C7C7)),
        listOf(Color(0xFF595959), Color(0xFFFFFFFF)),
    )

    fun writeBand(b: Int, x: Float? = null, y: Float? = null, l: Float? = null) {
        val c = latestCfg
        val cur = FotoFilmGrade.bandValues(c, b)
        val nx = (x ?: cur[0]).coerceIn(-1f, 1f)
        val ny = (y ?: cur[1]).coerceIn(-1f, 1f)
        val nl = (l ?: cur[2]).coerceIn(-1f, 1f)
        val next = when (b) {
            FotoFilmGrade.SHADOWS -> c.copy(
                gradeShadowsWarmth = nx, gradeShadowsTint = ny, gradeShadowsLevel = nl, gradeLift = 0f)
            FotoFilmGrade.MIDTONES -> c.copy(
                gradeMidtonesWarmth = nx, gradeMidtonesTint = ny, gradeMidtonesLevel = nl)
            else -> c.copy(
                gradeHighlightsWarmth = nx, gradeHighlightsTint = ny, gradeHighlightsLevel = nl, gradeGain = 0f)
        }
        latestSet(next)
    }

    fun resetBand() {
        writeBand(band, 0f, 0f, 0f)
        onCommit()
    }

    fun resetGrade() {
        latestSet(latestCfg.copy(
            gradeLift = 0f, gradeGain = 0f,
            gradeShadowsWarmth = 0f, gradeShadowsTint = 0f, gradeShadowsLevel = 0f,
            gradeMidtonesWarmth = 0f, gradeMidtonesTint = 0f, gradeMidtonesLevel = 0f,
            gradeHighlightsWarmth = 0f, gradeHighlightsTint = 0f, gradeHighlightsLevel = 0f,
            blackPoint = 0f, whitePoint = 1f,
        ))
        onCommit()
    }

    val vals = FotoFilmGrade.bandValues(cfg, band)
    val bx = vals[0]
    val by = vals[1]
    val bl = vals[2]
    val bandDirty = abs(bx) >= 0.004f || abs(by) >= 0.004f || abs(bl) >= 0.004f
    val allNeutral = FotoFilmGrade.isNeutral(cfg)

    fun castText(x: Float, y: Float): String {
        val hasX = abs(x) >= 0.005f
        val hasY = abs(y) >= 0.005f
        if (!hasX && !hasY) return ""
        if (hasX && hasY) {
            val h = if (x > 0f) "暖" else "冷"
            val v = if (y > 0f) "绿" else "品红"
            return if (abs(x) >= abs(y)) "$h·$v" else "$v·$h"
        }
        return if (hasX) (if (x > 0f) "暖" else "冷") else (if (y > 0f) "绿" else "品红")
    }
    val pct = (bl * 100f).roundToInt()
    val levelText = if (pct == 0) "" else (if (pct > 0) "+$pct" else "$pct")
    val reading = listOfNotNull(castText(bx, by).takeIf { it.isNotEmpty() }, levelText.takeIf { it.isNotEmpty() })
        .joinToString(" · ").ifEmpty { "中性" }

    val padShape = RoundedCornerShape(4.dp)
    val thumbRes = if (DvTheme.night.value) R.drawable.skin_slider_thumb_night
                   else R.drawable.skin_slider_thumb_day

    Column(
        Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp)
            .fpCard(padShape, edge = Fp.cardEdge, fill = Color.Transparent)
            .padding(Fp.cardPadH, Fp.cardPadV)
    ) {
        // ① 三档切换：[DvChip 暗舱键列 A] 整组 Bay + 滑片 Plate/Glow，非中性档保留琥珀点
        val dirtyBands = names.indices.filter { !FotoFilmGrade.isBandNeutral(cfg, it) }.toSet()
        DvChipGroup(names.toList(), band, { band = it },
            modifier = Modifier.fillMaxWidth(), dots = dirtyBands)

        // 读数行：当前档名 / 一句人话读数 / 本档回中
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(names[band], color = Dv.label1, fontSize = Fp.label.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(6.dp))
            Text(hints[band], color = Dv.label2, fontSize = Fp.micro.sp)
            Spacer(Modifier.weight(1f))
            Text(reading, color = if (bandDirty) Fp.accentText else Dv.label3,
                fontSize = Fp.micro.sp, fontWeight = if (bandDirty) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1)
            if (bandDirty) {
                Spacer(Modifier.width(8.dp))
                Text("回中", color = Fp.accentText, fontSize = Fp.micro.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(Fp.rSm)).iosTap(pressDim = 0.6f, haptic = true) { resetBand() }
                        .padding(horizontal = 4.dp, vertical = 3.dp))
            }
        }

        // ② 色盘：横 = 冷暖，纵 = 绿品；21dp 滚花珠标
        BoxWithConstraints(Modifier.fillMaxWidth().height(172.dp)) {
        val halfW = (maxWidth - 32.dp) / 2f
        val halfH = (172.dp - 32.dp) / 2f
        Canvas(
            Modifier.matchParentSize().clip(padShape)
                .border(1.dp, Dv.track.copy(alpha = 0.55f), padShape)
                .pointerInput(band) {
                    fun setPad(p: Offset) {
                        val inset = 16.dp.toPx()
                        val spanX = (size.width / 2f - inset).coerceAtLeast(1f)
                        val spanY = (size.height / 2f - inset).coerceAtLeast(1f)
                        var x = ((p.x - size.width / 2f) / spanX).coerceIn(-1f, 1f)
                        var y = ((size.height / 2f - p.y) / spanY).coerceIn(-1f, 1f)
                        if (abs(x) < .06f && abs(y) < .06f) { x = 0f; y = 0f }
                        writeBand(band, x = x, y = y)
                    }
                    detectTapGestures { p -> setPad(p); onCommit(); Haptics.tick(ctx) }
                }
                .pointerInput(band) {
                    fun setPad(p: Offset) {
                        val inset = 16.dp.toPx()
                        val spanX = (size.width / 2f - inset).coerceAtLeast(1f)
                        val spanY = (size.height / 2f - inset).coerceAtLeast(1f)
                        var x = ((p.x - size.width / 2f) / spanX).coerceIn(-1f, 1f)
                        var y = ((size.height / 2f - p.y) / spanY).coerceIn(-1f, 1f)
                        if (abs(x) < .06f && abs(y) < .06f) { x = 0f; y = 0f }
                        writeBand(band, x = x, y = y)
                    }
                    detectDragGestures(
                        onDragStart = { p -> setPad(p); Haptics.tick(ctx) },
                        onDrag = { change, _ -> setPad(change.position); change.consume() },
                        onDragEnd = { onCommit() },
                        onDragCancel = { onCommit() },
                    )
                }
        ) {
            val inset = 16.dp.toPx()
            val w = size.width
            val h = size.height
            val wash = washes[band]
            drawRect(color = grounds[band])
            // 冷蓝 → 透明 → 暖橙（横向）；绿 → 透明 → 品红（纵向）
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color(89, 128, 191).copy(alpha = wash),
                    0.5f to Color.Transparent,
                    1f to Color(230, 140, 51).copy(alpha = wash),
                ),
                topLeft = Offset.Zero, size = size,
            )
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color(102, 191, 89).copy(alpha = wash * 0.9f),
                    0.5f to Color.Transparent,
                    1f to Color(191, 77, 140).copy(alpha = wash * 0.9f),
                ),
                topLeft = Offset.Zero, size = size,
            )
            // 11×9 点阵，中心行/列更亮（读数参考线）
            for (i in 0..10) {
                for (j in 0..8) {
                    val gx = inset + (w - inset * 2) * i / 10f
                    val gy = inset + (h - inset * 2) * j / 8f
                    val centre = i == 5 || j == 4
                    drawCircle(Color.White.copy(alpha = if (centre) 0.65f else 0.38f),
                        radius = 1.4.dp.toPx(), center = Offset(gx, gy))
                }
            }
            // 中心准星
            drawCircle(Color.White.copy(alpha = 0.80f), radius = 4.5.dp.toPx(),
                center = Offset(w / 2f, h / 2f), style = Stroke(width = 1.4.dp.toPx()))
        }
        Image(
            painterResource(thumbRes), contentDescription = null, contentScale = ContentScale.Fit,
            modifier = Modifier.size(21.dp)
                .offset(x = maxWidth / 2f + halfW * bx - 10.5.dp,
                        y = 86.dp - halfH * by - 10.5.dp),
        )
        }

        // ③ 本档明暗：2dp 凹槽 + 20dp 小滚花珠
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp).height(28.dp)) {
        Canvas(
            Modifier.matchParentSize()
                .pointerInput(band) {
                    fun setLevel(p: Offset) {
                        val h = size.height.toFloat()
                        val usable = maxOf(size.width - h, 1f)
                        var l = ((p.x - h / 2f) / usable).coerceIn(0f, 1f) * 2f - 1f
                        if (abs(l) < .04f) l = 0f
                        writeBand(band, l = l)
                    }
                    detectTapGestures { p -> setLevel(p); onCommit(); Haptics.tick(ctx) }
                }
                .pointerInput(band) {
                    fun setLevel(p: Offset) {
                        val h = size.height.toFloat()
                        val usable = maxOf(size.width - h, 1f)
                        var l = ((p.x - h / 2f) / usable).coerceIn(0f, 1f) * 2f - 1f
                        if (abs(l) < .04f) l = 0f
                        writeBand(band, l = l)
                    }
                    detectDragGestures(
                        onDragStart = { p -> setLevel(p); Haptics.tick(ctx) },
                        onDrag = { change, _ -> setLevel(change.position); change.consume() },
                        onDragEnd = { onCommit() },
                        onDragCancel = { onCommit() },
                    )
                }
        ) {
            val h = size.height
            val railW = maxOf(size.width - 20.dp.toPx(), 1f)
            val railY = (h - 2.dp.toPx()) / 2f
            drawRoundRect(
                color = if (DvTheme.night.value) Color(0xFF0C0C0E) else Color(0xFFCFC6BE),
                topLeft = Offset(10.dp.toPx(), railY),
                size = Size(railW, 2.dp.toPx()),
                cornerRadius = CornerRadius(1.dp.toPx()),
            )
            drawRect(color = Color.White.copy(alpha = 0.35f),
                topLeft = Offset(size.width / 2f - 0.5.dp.toPx(), h * 0.25f),
                size = Size(1.dp.toPx(), h * 0.5f))
        }
        Image(
            painterResource(thumbRes), contentDescription = null, contentScale = ContentScale.Fit,
            modifier = Modifier.size(20.dp)
                .offset(x = (maxWidth - 20.dp) * ((bl + 1f) / 2f), y = 4.dp),
        )
        }

        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("横 冷暖 · 纵 绿品 · 条 明暗", color = Dv.label3, fontSize = Fp.micro.sp,
                modifier = Modifier.weight(1f))
            FpAction("复位分级", compact = true, enabled = !allNeutral) { resetGrade() }
        }
    }
}

/** [v2.9 §7.2] 平底发丝容器：无圆角大卡、无投影、无橙色描边。 */
private fun Modifier.fpCard(shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(Fp.rMd),
                            edge: Color = Fp.cardEdge, fill: Color = Fp.raisedCard): Modifier =
    this.clip(shape).background(fill).border(1.dp, edge, shape)

@Composable
private fun SectionLabel(text: String, count: Int = -1) {
    Row(
        Modifier.fillMaxWidth().padding(start = Fp.gutter, end = Fp.gutter, top = Fp.groupTop, bottom = Fp.groupBottom).height(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(2.dp).height(11.dp).clip(RoundedCornerShape(1.dp)).background(Dv.track))
        Spacer(Modifier.width(8.dp))
        Text(text, color = Dv.label1, fontSize = 18.sp,
            fontFamily = Dv.nameSerif, fontWeight = FontWeight.Normal, maxLines = 1)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).height(1.dp).background(Fp.groupRule))
        if (count > 0) {
            Spacer(Modifier.width(8.dp))
            Mono("$count", color = Dv.label3, size = Fp.micro)
        }
    }
}

/**
 * 二级页签：无槽、无胶囊的「文字 + 琥珀短下划线」。
 *
 * 早先是一整条凹槽黑底（`Fp.well`），在带纹理的页面背景上像凭空嵌了一条黑带，
 * 和上面主分类的玻璃透镜条叠在一起就是「三层容器」。现在悬空排在主分类下方：
 * 选中是琥珀字 + 字下 16dp 圆头琥珀短线（随切换滑动），未选是次级暖灰字，
 * 未选且 dirty 时字右带 4dp 琥珀点 —— 与下方的分组刻线/卡片描边同一套发丝语汇。
 */
@Composable
private fun FpTabs(
    tabs: List<Pair<String, String>>,
    current: String,
    dirty: Set<String>,
    reduceMotion: Boolean,
    onPick: (String) -> Unit,
) {
    val n = tabs.size.coerceAtLeast(1)
    val curIndex = tabs.indexOfFirst { it.first == current }.coerceIn(0, n - 1)
    val pos by animateFloatAsState(
        targetValue = curIndex.toFloat(),
        animationSpec = if (reduceMotion) snap() else tween(Motion.FLOW, easing = Motion.glide),
        label = "subTabSlide",
    )
    Box(Modifier.fillMaxWidth().height(Fp.subTabH)) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEach { (key, label) ->
                val sel = key == current
                val ink by animateColorAsState(
                    if (sel) Dv.label1 else Dv.label3,
                    if (reduceMotion) snap() else tween(Motion.QUICK), label = "subTabInk")
                Row(
                    Modifier.weight(1f).fillMaxHeight()
                        .semantics { contentDescription = "打开${label}页" }
                        .iosTap(pressDim = 0.74f, haptic = true) { onPick(key) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, color = ink, fontSize = 14.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                        letterSpacing = 0.sp, maxLines = 1)
                    if (!sel && key in dirty) {
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.size(4.dp).clip(CircleShape).background(Dv.accentText))
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).align(Alignment.BottomCenter)
            .background(Dv.track.copy(alpha = 0.55f)))
        Canvas(Modifier.matchParentSize()) {
            val cell = size.width / n
            val cx = (pos + 0.5f) * cell
            val hh = 2.dp.toPx()
            val top = size.height - hh
            // [第 9 轮 P1-1] 选中文字正下方 2dp×32dp 短下划线，初始态与滚动后逐像素一致
            val uw = 32.dp.toPx()
            drawRect(
                color = Dv.accentText,
                topLeft = Offset(cx - uw / 2f, top),
                size = Size(uw, hh),
            )
        }
    }
}

/** [DvChip 暗舱键列 B] 等宽网格选择格：未选中纯文字，选中 Plate 28dp + Glow 44dp（外扩 8dp）。 */
@Composable
private fun FpOption(label: String, selected: Boolean, modifier: Modifier = Modifier,
                     sub: String? = null, onClick: () -> Unit) {
    val night = DvTheme.night.value
    val plateL = rememberProgressBitmap(chipRes("plate_l", night))
    val plateM = rememberProgressBitmap(chipRes("plate_m", night))
    val plateR = rememberProgressBitmap(chipRes("plate_r", night))
    val glowL = rememberProgressBitmap(chipRes("glow_l", night))
    val glowM = rememberProgressBitmap(chipRes("glow_m", night))
    val glowR = rememberProgressBitmap(chipRes("glow_r", night))
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier.heightIn(min = 40.dp)
            .iosTap(pressScale = 1f, pressDim = 1f, haptic = true) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        val gw = maxWidth
        if (selected) {
            Box(Modifier.offset(x = (-8).dp, y = (-2).dp).size(gw + 16.dp, 44.dp)) {
                ThreeSlice(glowL, glowM, glowR, 22.dp, Modifier.matchParentSize())
            }
            Box(Modifier.size(gw, 28.dp)) {
                ThreeSlice(plateL, plateM, plateR, 18.dp, Modifier.matchParentSize())
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(label, color = chipInk(night, selected),
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 2, lineHeight = 14.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (!sub.isNullOrEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(sub, color = Dv.label3, fontSize = Fp.micro.sp, maxLines = 1,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

@Composable
private fun ChoiceRow(title: String, options: List<Pair<String, String>>, current: String, columns: Int = 3, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp).fpCard().padding(Fp.cardPadH, Fp.cardPadV)) {
        if (title.isNotEmpty()) {
            Text(title, color = Dv.label1, fontSize = Fp.body.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
        }
        options.chunked(columns).forEachIndexed { ri, row ->
            if (ri > 0) Spacer(Modifier.height(Fp.cellGap))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Fp.cellGap)) {
                row.forEach { (k, l) -> FpOption(l, current == k, Modifier.weight(1f)) { onPick(k) } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, note: String, on: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val cardShape = RoundedCornerShape(Fp.rMd)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Fp.gutter)
            // [第 9 轮 P1-4 / P0-4] 条件行：透明底 + 1dp track 4dp 圆角 + 1px 内衬高光，
            // 不再铺 panelTop 平色、不用 1px 直角线框；左右 16dp、上下 14dp。
            .clip(cardShape)
            .drawBehind {
                if (on && enabled) drawLine(
                    if (DvTheme.night.value) Color(0xFF6E6B68) else Color.White.copy(alpha = 0.7f),
                    Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
            }
            .border(1.dp, Fp.track.copy(alpha = 0.55f), cardShape)
            .iosTap(enabled = enabled, pressDim = 0.85f) { onChange(!on) }
            .padding(horizontal = Fp.cardPadH, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = if (enabled) Dv.label1 else Fp.disabledInk,
                fontSize = Fp.body.sp, fontWeight = FontWeight.Medium)
            if (note.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(note, color = if (enabled) Dv.label3 else Fp.disabledInk, fontSize = Fp.micro.sp, lineHeight = 15.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        DvToggle(checked = on, onChange = onChange, desc = label, enabled = enabled)
    }
}

@Composable
private fun DvTextRow(label: String, value: String, placeholder: String, onChange: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember(value) { mutableStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 6.dp)) {
        Text(label, color = Dv.label3, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(2.dp))
        Box(Modifier.fillMaxWidth().background(Color.Transparent)
            .border(if (editing) 2.dp else 1.dp,
                if (editing) Dv.accentText else Fp.wellEdge,
                androidx.compose.ui.graphics.RectangleShape)
            .iosTap { editing = !editing }.padding(horizontal = 2.dp, vertical = 8.dp)) {
            Text(if (value.isEmpty()) placeholder else value,
                color = if (value.isEmpty()) Dv.label3 else Dv.label1,
                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (editing) {
            Spacer(Modifier.height(4.dp))
            Box(Modifier.fillMaxWidth().background(Color.Transparent)
                .border(2.dp, Dv.accentText, androidx.compose.ui.graphics.RectangleShape)
                .padding(horizontal = 2.dp, vertical = 8.dp)) {
                androidx.compose.foundation.text.BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = Dv.label1, fontSize = 14.sp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                FpAction("取消", compact = true, enabled = false) { editing = false }
                Spacer(Modifier.width(8.dp))
                FpAction("确定", compact = true) { onChange(draft.trim()); editing = false }
            }
        }
    }
}

@Composable
private fun FpAction(text: String, compact: Boolean = false, enabled: Boolean = true,
                     bg: Color? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(3.dp)
    Box(
        Modifier.height(34.dp).clip(shape)
            .background(bg ?: if (enabled) Dv.panelTop else Color.Transparent)
            .border(1.dp, if (enabled) Fp.track else Fp.wellEdge, shape)
            .iosTap(enabled = enabled, pressDim = 0.8f) { onClick() }
            .padding(horizontal = if (compact) 12.dp else 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) Dv.accentText else Fp.disabledInk,
            fontSize = Fp.micro.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun FpParamBlock(title: String, value: String, note: String? = null,
                         dirty: Boolean = false, dotReadout: Boolean = false,
                         content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp)
            .border(1.dp, Fp.track.copy(alpha = 0.55f), RoundedCornerShape(Fp.rMd))
            .padding(start = Fp.cardPadH, end = 8.dp, top = 8.dp, bottom = 2.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 26.dp).padding(end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dirty) {
                Box(Modifier.size(Fp.dirtyDot).clip(CircleShape).background(Dv.accentText))
                Spacer(Modifier.width(6.dp))
            }
            Text(title, color = Dv.label1, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            if (!note.isNullOrEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(note, color = Dv.label3, fontSize = 11.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.width(8.dp))
            DotReadout(value)
        }
        Spacer(Modifier.height(2.dp))
        content()
    }
}

@Composable
private fun FpAdvSection(title: String, count: Int, expanded: Boolean,
                         onToggle: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = Fp.gutter, vertical = 4.dp).fillMaxWidth()
                .clip(RoundedCornerShape(Fp.rMd))
                .drawBehind {
                    if (expanded) drawLine(
                        if (DvTheme.night.value) Color(0xFF6E6B68) else Color.White.copy(alpha = 0.7f),
                        Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
                }
                .border(1.dp, Fp.track.copy(alpha = 0.55f), RoundedCornerShape(Fp.rMd))
                .iosTap(pressDim = 0.86f) { onToggle() }
                .padding(horizontal = Fp.cardPadH, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(2.dp).height(11.dp).clip(RoundedCornerShape(1.dp)).background(Dv.track))
            Spacer(Modifier.width(8.dp))
            Text(title, color = Dv.label1, fontSize = 18.sp, fontFamily = Dv.nameSerif,
                maxLines = 1, modifier = Modifier.weight(1f))
            Text("进阶", color = Dv.label3, fontSize = Fp.micro.sp)
            if (count > 0) { Spacer(Modifier.width(6.dp)); Mono("$count", color = Dv.label3, size = Fp.micro) }
            Spacer(Modifier.width(10.dp))
            val chev = if (DvTheme.night.value) R.drawable.ic_sub_chevron_night else R.drawable.ic_sub_chevron_day
            Image(painterResource(chev), contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = if (expanded) 180f else 0f })
        }
        if (expanded) content()
    }
}

@Composable
private fun FpDepSection(title: String, gateName: String, count: Int, on: Boolean, expanded: Boolean, flash: Boolean,
                         onExpand: () -> Unit, onEnable: () -> Unit, onDisabledTap: () -> Unit,
                         content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = Fp.gutter, vertical = 4.dp).fillMaxWidth()
                .clip(RoundedCornerShape(Fp.rMd))
                .drawBehind {
                    if (on) drawLine(
                        if (DvTheme.night.value) Color(0xFF6E6B68) else Color.White.copy(alpha = 0.7f),
                        Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
                }
                .border(1.dp, Fp.track.copy(alpha = 0.55f), RoundedCornerShape(Fp.rMd))
                .padding(start = Fp.cardPadH, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f).iosTap { onExpand() }.padding(vertical = 3.dp)
            ) {
                Text(title, color = if (on) Dv.label1 else Dv.label2, fontSize = Fp.body.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1)
                Spacer(Modifier.height(2.dp))
                Text("需开启$gateName · $count 项", color = if (on) Dv.label3 else Fp.disabledInk, fontSize = Fp.micro.sp)
            }
            Spacer(Modifier.width(8.dp))
            FpAction(
                text = if (on) (if (expanded) "收起" else "展开") else "开启",
                compact = true,
                onClick = { if (on) onExpand() else onEnable() },
            )
        }
        if (expanded) {
            Spacer(Modifier.height(2.dp))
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
            .heightIn(min = 36.dp).background(Dv.panelTop)
            .border(1.dp, Fp.track.copy(alpha = 0.55f), androidx.compose.ui.graphics.RectangleShape)
            .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).height(4.dp).clip(CircleShape).background(Dv.accentText))
        Spacer(Modifier.width(8.dp))
        Text(text, color = Dv.label2, fontSize = 11.sp, modifier = Modifier.weight(1f))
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
    Row(Modifier.fillMaxWidth().padding(start = Fp.gutter, end = Fp.gutter, top = 12.dp, bottom = 2.dp).height(20.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(2.dp).height(9.dp).clip(RoundedCornerShape(1.dp)).background(Dv.track))
        Spacer(Modifier.width(6.dp))
        Text(title, color = Dv.label2, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp)
        Spacer(Modifier.width(6.dp))
        Mono("$count", color = Dv.label3, size = Fp.micro)
        Spacer(Modifier.weight(1f))
        Box(Modifier.height(1.dp).weight(1f).background(Fp.groupRule))
    }
}

@Composable
private fun FpChoiceGroup(title: String, options: List<Pair<String, String>>, current: String,
                          columns: Int = 3, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp)
        .fpCard().padding(Fp.cardPadH, Fp.cardPadV)) {
        if (title.isNotEmpty()) {
            Text(title, color = Dv.label1, fontSize = Fp.body.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
        }
        options.chunked(columns).forEachIndexed { ri, row ->
            if (ri > 0) Spacer(Modifier.height(Fp.cellGap))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Fp.cellGap)) {
                row.forEach { (k, l) -> FpOption(l, current == k, Modifier.weight(1f)) { onPick(k) } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 片幅格式选择：每格带一张按格式比例现画的小画框缩略图（不依赖资源位图）。 */
@Composable
private fun FpFormatGrid(current: String, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp)
        .fpCard(RoundedCornerShape(Fp.rMd)).padding(Fp.cardPadH, Fp.cardPadV)) {
        FotoFilmFormats.ALL.chunked(2).forEachIndexed { ri, row ->
            if (ri > 0) Spacer(Modifier.height(Fp.cellGap))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Fp.cellGap)) {
                row.forEach { f ->
                    val sel = current == f.id
                    val shape = RoundedCornerShape(3.dp)
                    Row(
                        Modifier.weight(1f).heightIn(min = 46.dp).clip(shape)
                            .background(if (sel) Fp.selectedFill else Color.Transparent)
                            .border(1.dp, if (sel) Fp.selectedEdge else Fp.idleEdge, shape)
                            .iosTap(pressDim = 0.84f, haptic = true) { onPick(f.id) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val a = f.aspect
                        val tw: Float; val th: Float
                        if (a <= 0f) { tw = 26f; th = 18f }
                        else if (a >= 34f / 22f) { tw = 34f; th = 34f / a }
                        else { tw = 22f * a; th = 22f }
                        Box(Modifier.width(38.dp).height(26.dp), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(tw.dp, th.dp).clip(RoundedCornerShape(1.dp))
                                .background(Color.Transparent)
                                .border(1.dp, Dv.track, RoundedCornerShape(1.dp)))
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.label, color = if (sel) Dv.label1 else Dv.label2, fontSize = Fp.label.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(1.dp))
                            Text(f.note, color = Dv.label3, fontSize = Fp.micro.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun FpPrintFrameGroup(title: String, options: List<Pair<String, String>>, current: String,
                              gateOk: Boolean, gated: Boolean, columns: Int = 3, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp)
        .fpCard().padding(Fp.cardPadH, Fp.cardPadV)) {
        if (title.isNotEmpty()) {
            Text(title, color = Dv.label1, fontSize = Fp.body.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
        }
        options.chunked(columns).forEachIndexed { ri, row ->
            if (ri > 0) Spacer(Modifier.height(Fp.cellGap))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Fp.cellGap)) {
                row.forEach { (k, l) ->
                    // 仅当当前 printFrameGate 不属于七大印刷片门时才显示短标；
                    // 条件已满足时不给矛盾提示。
                    val needsGate = gated && !gateOk && (k == "film" || k == "film-positive" || k == "emulsion")
                    FpOption(l, current == k, Modifier.weight(1f),
                        sub = if (needsGate) "需印刷片门" else null) { onPick(k) }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun FpSearchField(query: String, onChange: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 8.dp)
            .height(44.dp).fpCard(RoundedCornerShape(Fp.rMd)).padding(horizontal = 12.dp),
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
                        Text("${list.size}", color = Dv.label3, fontSize = Fp.micro.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(if (opened == name) "⌃" else "⌄", color = Fp.accentText, fontSize = Fp.micro.sp)
                    }
                }
                item {
                    if (query.isNotEmpty() || opened == name) {
                        list.chunked(3).forEach { row ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = Fp.gutter, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(Fp.tabGap)) {
                                row.forEachIndexed { idx, f -> FilmCard(f, f.id == cfg.filmId, Modifier.weight(1f), slot = idx % 3) {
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
private fun FilmCard(
    f: FotuFilm.Stock, selected: Boolean, modifier: Modifier = Modifier,
    slot: Int = 0, onClick: () -> Unit,
) {
    // [v2.5 规格 §4.6] 与引擎一共用 FilmBoxMap 成品盒图，盒面文字已烘焙，禁止叠字
    val night = DvTheme.night.value
    val boxRes = FilmBoxMap.box(f.id, night)
    val rotation = when (slot % 3) { 0 -> -10f; 1 -> -7f; else -> -11f }
    val sub = f.brand + (f.kindMark().takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "")
    Column(modifier.width(112.dp).padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (night) {
            Box(Modifier.size(width = 108.dp, height = 106.dp)
                .iosTap(pressScale = 0.96f, pressDim = 0.92f, haptic = true, onClick = onClick)) {
                Image(painterResource(R.drawable.skin_film_well_night), null,
                    contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                Image(painterResource(boxRes), contentDescription = f.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.width(84.dp).align(Alignment.Center).offset(y = (-6).dp)
                        .graphicsLayer { rotationZ = rotation })
                Text(f.name, color = Dv.label1, fontSize = 13.sp,
                    fontFamily = Dv.serif, fontWeight = FontWeight.Normal,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).fillMaxWidth())
                if (selected) Box(Modifier.matchParentSize()
                    .border(1.5.dp, Dv.accent, RoundedCornerShape(12.dp)))
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Text(sub, color = Dv.label2, fontSize = 11.sp, maxLines = 1)
                if (selected) {
                    Spacer(Modifier.width(6.dp))
                    Text("使用中", color = Dv.accentText, fontSize = 11.sp, maxLines = 1)
                }
            }
        } else {
            Column(Modifier.iosTap(pressScale = 0.96f, pressDim = 0.92f, haptic = true, onClick = onClick),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Image(painterResource(boxRes), contentDescription = f.name,
                    contentScale = ContentScale.Fit, modifier = Modifier.width(84.dp))
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (selected) {
                        Box(Modifier.size(4.dp).clip(CircleShape).background(Dv.accent))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(f.name, color = if (selected) Dv.accent else Dv.label1,
                        fontSize = 13.sp, fontFamily = Dv.serif, fontWeight = FontWeight.Normal,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { contentDescription = f.name })
                }
                Text(sub, color = Dv.label2, fontSize = 11.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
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
                .drawBehind {
                    if (selected) drawLine(
                        if (DvTheme.night.value) Color(0xFF6E6B68) else Color.White.copy(alpha = 0.7f),
                        Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
                }
                .border(1.dp, Fp.track.copy(alpha = if (selected) 0.85f else 0.55f), shape)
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
        o.put("diffusionFamily", cfg.diffusionFamily)
        o.put("diffusionGrade", cfg.diffusionGrade.toDouble())
        o.put("diffusionStrength", cfg.diffusionStrength.toDouble())
        o.put("diffusionFocal", cfg.diffusionFocal.toDouble())
        o.put("shitsukanThreshold", cfg.shitsukanThreshold.toDouble())
        o.put("shitsukanSoftness", cfg.shitsukanSoftness.toDouble())
        o.put("shitsukanVeil", cfg.shitsukanVeil.toDouble())
        o.put("shitsukanHighlightStart", cfg.shitsukanHighlightStart.toDouble())
        o.put("shitsukanDesat", cfg.shitsukanDesat.toDouble())
        o.put("shitsukanBlackSuppress", cfg.shitsukanBlackSuppress.toDouble())
        o.put("shitsukanBloomGain", cfg.shitsukanBloomGain.toDouble())
        o.put("shitsukanRadius", cfg.shitsukanRadius.toDouble())
        o.put("scanNegative", cfg.scanNegative)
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
        o.put("gradeShadowsWarmth", cfg.gradeShadowsWarmth.toDouble())
        o.put("gradeShadowsTint", cfg.gradeShadowsTint.toDouble())
        o.put("gradeShadowsLevel", cfg.gradeShadowsLevel.toDouble())
        o.put("gradeMidtonesWarmth", cfg.gradeMidtonesWarmth.toDouble())
        o.put("gradeMidtonesTint", cfg.gradeMidtonesTint.toDouble())
        o.put("gradeMidtonesLevel", cfg.gradeMidtonesLevel.toDouble())
        o.put("gradeHighlightsWarmth", cfg.gradeHighlightsWarmth.toDouble())
        o.put("gradeHighlightsTint", cfg.gradeHighlightsTint.toDouble())
        o.put("gradeHighlightsLevel", cfg.gradeHighlightsLevel.toDouble())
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
        o.put("pfFrameNo", cfg.pfFrameNo.toDouble())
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
        o.put("wbKelvin", cfg.wbKelvin.toDouble()); o.put("wbTint", cfg.wbTint.toDouble())
        o.put("sceneLight", cfg.sceneLight); o.put("sceneKelvin", cfg.sceneKelvin.toDouble())
        o.put("wrattenFilter", cfg.wrattenFilter); o.put("filmFormat", cfg.filmFormat)
        o.put("geoRotate", cfg.geoRotate); o.put("geoFlipH", cfg.geoFlipH); o.put("geoFlipV", cfg.geoFlipV)
        o.put("geoStraighten", cfg.geoStraighten.toDouble())
        o.put("geoPerspV", cfg.geoPerspV.toDouble()); o.put("geoPerspH", cfg.geoPerspH.toDouble())
        o.put("scanContrast", cfg.scanContrast.toDouble()); o.put("scanLight", cfg.scanLight)
        o.put("scanNeutralize", cfg.scanNeutralize.toDouble())
        o.put("scanTrimLow", cfg.scanTrimLow.toDouble()); o.put("scanTrimHigh", cfg.scanTrimHigh.toDouble())
        o.put("selOn", cfg.selOn); o.put("selKind", cfg.selKind)
        o.put("selU", cfg.selU.toDouble()); o.put("selV", cfg.selV.toDouble())
        o.put("selRange", cfg.selRange.toDouble()); o.put("selSoft", cfg.selSoft.toDouble())
        o.put("selEv", cfg.selEv.toDouble()); o.put("selWarmth", cfg.selWarmth.toDouble()); o.put("selTint", cfg.selTint.toDouble())
        o.put("selHighlights", cfg.selHighlights.toDouble()); o.put("selShadows", cfg.selShadows.toDouble())
        o.put("selSaturation", cfg.selSaturation.toDouble()); o.put("selVibrance", cfg.selVibrance.toDouble())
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
            diffusionFamily = o.optString("diffusionFamily", base.diffusionFamily),
            diffusionGrade = o.optDouble("diffusionGrade", base.diffusionGrade.toDouble()).toFloat(),
            diffusionStrength = o.optDouble("diffusionStrength", base.diffusionStrength.toDouble()).toFloat(),
            diffusionFocal = o.optDouble("diffusionFocal", base.diffusionFocal.toDouble()).toFloat(),
            shitsukanThreshold = o.optDouble("shitsukanThreshold", base.shitsukanThreshold.toDouble()).toFloat(),
            shitsukanSoftness = o.optDouble("shitsukanSoftness", base.shitsukanSoftness.toDouble()).toFloat(),
            shitsukanVeil = o.optDouble("shitsukanVeil", base.shitsukanVeil.toDouble()).toFloat(),
            shitsukanHighlightStart = o.optDouble("shitsukanHighlightStart", base.shitsukanHighlightStart.toDouble()).toFloat(),
            shitsukanDesat = o.optDouble("shitsukanDesat", base.shitsukanDesat.toDouble()).toFloat(),
            shitsukanBlackSuppress = o.optDouble("shitsukanBlackSuppress", base.shitsukanBlackSuppress.toDouble()).toFloat(),
            shitsukanBloomGain = o.optDouble("shitsukanBloomGain", base.shitsukanBloomGain.toDouble()).toFloat(),
            shitsukanRadius = o.optDouble("shitsukanRadius", base.shitsukanRadius.toDouble()).toFloat(),
            scanNegative = o.optBoolean("scanNegative", base.scanNegative),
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
            gradeShadowsWarmth = o.optDouble("gradeShadowsWarmth", base.gradeShadowsWarmth.toDouble()).toFloat(),
            gradeShadowsTint = o.optDouble("gradeShadowsTint", base.gradeShadowsTint.toDouble()).toFloat(),
            gradeShadowsLevel = o.optDouble("gradeShadowsLevel", base.gradeShadowsLevel.toDouble()).toFloat(),
            gradeMidtonesWarmth = o.optDouble("gradeMidtonesWarmth", base.gradeMidtonesWarmth.toDouble()).toFloat(),
            gradeMidtonesTint = o.optDouble("gradeMidtonesTint", base.gradeMidtonesTint.toDouble()).toFloat(),
            gradeMidtonesLevel = o.optDouble("gradeMidtonesLevel", base.gradeMidtonesLevel.toDouble()).toFloat(),
            gradeHighlightsWarmth = o.optDouble("gradeHighlightsWarmth", base.gradeHighlightsWarmth.toDouble()).toFloat(),
            gradeHighlightsTint = o.optDouble("gradeHighlightsTint", base.gradeHighlightsTint.toDouble()).toFloat(),
            gradeHighlightsLevel = o.optDouble("gradeHighlightsLevel", base.gradeHighlightsLevel.toDouble()).toFloat(),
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
            pfFrameNo = o.optDouble("pfFrameNo", base.pfFrameNo.toDouble()).toFloat(),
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
            wbKelvin = o.optDouble("wbKelvin", base.wbKelvin.toDouble()).toFloat(),
            wbTint = o.optDouble("wbTint", base.wbTint.toDouble()).toFloat(),
            sceneLight = o.optString("sceneLight", base.sceneLight),
            sceneKelvin = o.optDouble("sceneKelvin", base.sceneKelvin.toDouble()).toFloat(),
            wrattenFilter = o.optString("wrattenFilter", base.wrattenFilter),
            filmFormat = o.optString("filmFormat", base.filmFormat),
            geoRotate = o.optInt("geoRotate", base.geoRotate),
            geoFlipH = o.optBoolean("geoFlipH", base.geoFlipH),
            geoFlipV = o.optBoolean("geoFlipV", base.geoFlipV),
            geoStraighten = o.optDouble("geoStraighten", base.geoStraighten.toDouble()).toFloat(),
            geoPerspV = o.optDouble("geoPerspV", base.geoPerspV.toDouble()).toFloat(),
            geoPerspH = o.optDouble("geoPerspH", base.geoPerspH.toDouble()).toFloat(),
            scanContrast = o.optDouble("scanContrast", base.scanContrast.toDouble()).toFloat(),
            scanLight = o.optString("scanLight", base.scanLight),
            scanNeutralize = o.optDouble("scanNeutralize", base.scanNeutralize.toDouble()).toFloat(),
            scanTrimLow = o.optDouble("scanTrimLow", base.scanTrimLow.toDouble()).toFloat(),
            scanTrimHigh = o.optDouble("scanTrimHigh", base.scanTrimHigh.toDouble()).toFloat(),
            selOn = o.optBoolean("selOn", base.selOn),
            selKind = o.optString("selKind", base.selKind),
            selU = o.optDouble("selU", base.selU.toDouble()).toFloat(),
            selV = o.optDouble("selV", base.selV.toDouble()).toFloat(),
            selRange = o.optDouble("selRange", base.selRange.toDouble()).toFloat(),
            selSoft = o.optDouble("selSoft", base.selSoft.toDouble()).toFloat(),
            selEv = o.optDouble("selEv", base.selEv.toDouble()).toFloat(),
            selWarmth = o.optDouble("selWarmth", base.selWarmth.toDouble()).toFloat(),
            selTint = o.optDouble("selTint", base.selTint.toDouble()).toFloat(),
            selHighlights = o.optDouble("selHighlights", base.selHighlights.toDouble()).toFloat(),
            selShadows = o.optDouble("selShadows", base.selShadows.toDouble()).toFloat(),
            selSaturation = o.optDouble("selSaturation", base.selSaturation.toDouble()).toFloat(),
            selVibrance = o.optDouble("selVibrance", base.selVibrance.toDouble()).toFloat(),
        )
    }.getOrDefault(base)
}
