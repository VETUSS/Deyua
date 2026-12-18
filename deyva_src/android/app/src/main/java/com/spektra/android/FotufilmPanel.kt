package com.spektra.android

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spektralab.engine.FotuFilm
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
        return listOf("彩色负片", "反转片", "一次成像", "黑白").mapNotNull { k -> byKind[k]?.let { k to it } }
    }
}

fun FotufilmCfg.resetTab(tab: String): FotufilmCfg = when (tab) {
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
    modifier: Modifier = Modifier,
    scrollState: androidx.compose.foundation.ScrollState = rememberScrollState(),
) {
    var tab by remember { mutableStateOf("films") }
    val stock = FotufilmCatalog.film(cfg.filmId)
    val mediums = remember(cfg.filmId) { FotufilmEngine.mediaFor(cfg.filmId) }

    Column(modifier.fillMaxWidth().fillMaxHeight().verticalScroll(scrollState).padding(vertical = 2.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stock?.name ?: "未安装", color = Dv.label1, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(FotufilmEngine.mediumLabel(cfg.mediumId) + (stock?.kindMark()?.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "") + " · " + (if (available) "FotoFilm" else "未安装"), color = Dv.label3, fontSize = 10.5.sp)
            }
            DvHistButton("撤销", canUndo) { onUndo() }
            DvHistButton("重做", canRedo, mirror = true) { onRedo() }
        }
        Hairline(alpha = 0.06f)

        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                        .background(if (tab == "films") Dv.accent.copy(alpha = 0.14f) else Dv.root.copy(alpha = 0.5f))
                        .iosTap(pressDim = 0.72f) { tab = "films" }
                        .padding(vertical = 7.dp)
                ) {
                    Text("胶片", color = if (tab == "films") Dv.accent else Dv.label3, fontSize = 11.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontWeight = if (tab == "films") FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.fillMaxWidth())
                }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                        .background(if (tab == "media") Dv.accent.copy(alpha = 0.14f) else Dv.root.copy(alpha = 0.5f))
                        .iosTap(pressDim = 0.72f) { tab = "media" }
                        .padding(vertical = 7.dp)
                ) {
                    Text("介质", color = if (tab == "media") Dv.accent else Dv.label3, fontSize = 11.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontWeight = if (tab == "media") FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.fillMaxWidth())
                }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                        .background(if (tab == "tone") Dv.accent.copy(alpha = 0.14f) else Dv.root.copy(alpha = 0.5f))
                        .iosTap(pressDim = 0.72f) { tab = "tone" }
                        .padding(vertical = 7.dp)
                ) {
                    Text("影调", color = if (tab == "tone") Dv.accent else Dv.label3, fontSize = 11.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontWeight = if (tab == "tone") FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.fillMaxWidth())
                }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                        .background(if (tab == "colour") Dv.accent.copy(alpha = 0.14f) else Dv.root.copy(alpha = 0.5f))
                        .iosTap(pressDim = 0.72f) { tab = "colour" }
                        .padding(vertical = 7.dp)
                ) {
                    Text("色彩", color = if (tab == "colour") Dv.accent else Dv.label3, fontSize = 11.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontWeight = if (tab == "colour") FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.fillMaxWidth())
                }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                        .background(if (tab == "film") Dv.accent.copy(alpha = 0.14f) else Dv.root.copy(alpha = 0.5f))
                        .iosTap(pressDim = 0.72f) { tab = "film" }
                        .padding(vertical = 7.dp)
                ) {
                    Text("冲洗", color = if (tab == "film") Dv.accent else Dv.label3, fontSize = 11.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontWeight = if (tab == "film") FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.fillMaxWidth())
                }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                        .background(if (tab == "grain") Dv.accent.copy(alpha = 0.14f) else Dv.root.copy(alpha = 0.5f))
                        .iosTap(pressDim = 0.72f) { tab = "grain" }
                        .padding(vertical = 7.dp)
                ) {
                    Text("颗粒", color = if (tab == "grain") Dv.accent else Dv.label3, fontSize = 11.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontWeight = if (tab == "grain") FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.fillMaxWidth())
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                        .background(if (tab == "halo") Dv.accent.copy(alpha = 0.14f) else Dv.root.copy(alpha = 0.5f))
                        .iosTap(pressDim = 0.72f) { tab = "halo" }
                        .padding(vertical = 7.dp)
                ) {
                    Text("光晕", color = if (tab == "halo") Dv.accent else Dv.label3, fontSize = 11.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontWeight = if (tab == "halo") FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.fillMaxWidth())
                }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                        .background(if (tab == "lens") Dv.accent.copy(alpha = 0.14f) else Dv.root.copy(alpha = 0.5f))
                        .iosTap(pressDim = 0.72f) { tab = "lens" }
                        .padding(vertical = 7.dp)
                ) {
                    Text("镜头", color = if (tab == "lens") Dv.accent else Dv.label3, fontSize = 11.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontWeight = if (tab == "lens") FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.fillMaxWidth())
                }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                        .background(if (tab == "paper") Dv.accent.copy(alpha = 0.14f) else Dv.root.copy(alpha = 0.5f))
                        .iosTap(pressDim = 0.72f) { tab = "paper" }
                        .padding(vertical = 7.dp)
                ) {
                    Text("相纸", color = if (tab == "paper") Dv.accent else Dv.label3, fontSize = 11.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontWeight = if (tab == "paper") FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.fillMaxWidth())
                }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                        .background(if (tab == "view") Dv.accent.copy(alpha = 0.14f) else Dv.root.copy(alpha = 0.5f))
                        .iosTap(pressDim = 0.72f) { tab = "view" }
                        .padding(vertical = 7.dp)
                ) {
                    Text("光学", color = if (tab == "view") Dv.accent else Dv.label3, fontSize = 11.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontWeight = if (tab == "view") FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.fillMaxWidth())
                }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                        .background(if (tab == "frame") Dv.accent.copy(alpha = 0.14f) else Dv.root.copy(alpha = 0.5f))
                        .iosTap(pressDim = 0.72f) { tab = "frame" }
                        .padding(vertical = 7.dp)
                ) {
                    Text("边框", color = if (tab == "frame") Dv.accent else Dv.label3, fontSize = 11.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontWeight = if (tab == "frame") FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.fillMaxWidth())
                }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                        .background(if (tab == "sptv") Dv.accent.copy(alpha = 0.14f) else Dv.root.copy(alpha = 0.5f))
                        .iosTap(pressDim = 0.72f) { tab = "sptv" }
                        .padding(vertical = 7.dp)
                ) {
                    Text("水印", color = if (tab == "sptv") Dv.accent else Dv.label3, fontSize = 11.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontWeight = if (tab == "sptv") FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.fillMaxWidth())
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        Hairline(alpha = 0.04f)

        if (!available) {
            Text(unavailableReason ?: "FotoFilm 引擎未安装。", color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 8.dp))
        }

        if (tab != "films" && tab != "media") {
            val note = when (tab) {
                "tone" -> "高光/阴影是印相曲线两端；提暗部·收高光·印相校正作用在更细的层次上。"
                "colour" -> "饱和度 1 是原样；层间抑制是乳剂层之间的化学串扰；分级是印片的提升/增益。"
                "film" -> "相机预闪 / 过期 / 漂白 / 推拉显影都发生在冲洗之前或冲洗中。"
                "grain" -> "颗粒总量与大小；开了「真胶片颗粒」后，彩色颗粒/扫描柔度/三层分量才生效。"
                "halo" -> "光晕是强光在片基里回弹；层间扩散与边缘对比决定相邻乳剂层互相影响。"
                "lens" -> "色边发生在镜头与胶片之间；聚光/漫射是放大机的光源类型。"
                "paper" -> "光学印片机打开后灯温、滤镜与三色光合才参与成像；数字参考样式只在「数字参考」介质下生效。"
                "view" -> "冲印之后的观看调整（上游 view 槽），不改底片密度。"
                "frame" -> "135 / 120 的片边走「引擎一材料」（rebate）；Super35 / 16mm / Instax 的胶片边与相纸 / 留白走「印刷边框」（print_frame）。两者只生效一层。rfn（光圈）/ rholes（黑白齿孔）经多组真机条件复测宿主均为 diff=0，当前宿主版本忽略，故不放在面板上。日期水印按上游 DATE BACK 发 rdate / place / corner / style / size / insets 槽，有片边印在片上、无片边印在画面角上；当前宿主版本不支持上游新加的亮度与颜色槽，故面板不提供这两项。"
                "sptv" -> "上游 SPTV 趣味新闻水印：手绘矢量台标 + 频道胶囊 + 直播角标 + 底部新闻条，整层叠在成片上；预览与导出走同一段绘制。"
                else -> ""
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                Text(note, color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp)
                Box(Modifier.clip(RoundedCornerShape(6.dp)).background(Dv.root.copy(alpha = 0.7f))
                    .iosTap(pressDim = 0.7f) { onCfg(cfg.resetTab(tab)) }.padding(horizontal = 9.dp, vertical = 4.dp)) {
                    Text("复位本页", color = Dv.accent.copy(alpha = 0.85f), fontSize = 10.5.sp)
                }
            }
        }

        when (tab) {
            "films" -> Column(Modifier.fillMaxWidth()) {
                FotufilmCatalog.groups().forEach { (name, list) ->
                    FilmGroup(name, list, cfg.filmId) { f ->
                        onCfg(cfg.copy(filmId = f.id, mediumId = FotufilmEngine.defaultMedium(f.id)))
                    }
                }
            }
            "media" -> Column(Modifier.fillMaxWidth()) {
                FotufilmEngine.mediumGroups(mediums).forEach { (groupName, groupNote, items) ->
                    MediumGroup(groupName, groupNote, items, cfg.mediumId) { m -> onCfg(cfg.copy(mediumId = m)) }
                }
                Text("介质决定印相/扫描那一步：相纸是投影印相，电影印片是拷贝印制，Ilfochrome 是银盐直印；「数字参考」「负片」「Cineon Log」不印纸。换卷时会回到这支卷的默认介质。",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 10.dp))
            }
            "tone" -> Column(Modifier.fillMaxWidth()) {
                SectionLabel("胶片强度")
                ParamBlock("胶片强度", "%.2f".format(cfg.filmStrength), note = "1 = 纯胶片，0 = 原片") {
                    TickerSlider(cfg.filmStrength, { onCfg(cfg.copy(filmStrength = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                SectionLabel("曲线")
                ParamBlock("曝光", "%+.2f 档".format(cfg.exposureEv), note = "底片受光量") {
                    TickerSlider(cfg.exposureEv, { onCfg(cfg.copy(exposureEv = it)) }, {}, -2.0f..2.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                }
                ParamBlock("高光", "%+.2f".format(cfg.highlights), note = "往右收高光") {
                    TickerSlider(cfg.highlights, { onCfg(cfg.copy(highlights = it)) }, {}, -1.0f..1.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                }
                ParamBlock("阴影", "%+.2f".format(cfg.shadows), note = "往右提阴影") {
                    TickerSlider(cfg.shadows, { onCfg(cfg.copy(shadows = it)) }, {}, -1.0f..1.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                }
                SectionLabel("印相（相纸）")
                ParamBlock("提暗部", "%.2f".format(cfg.shadowDetail), note = "实测仅数字参考介质生效") {
                    TickerSlider(cfg.shadowDetail, { onCfg(cfg.copy(shadowDetail = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("收高光", "%.2f".format(cfg.highlightDetail), note = "实测仅数字参考介质生效") {
                    TickerSlider(cfg.highlightDetail, { onCfg(cfg.copy(highlightDetail = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("印相校正", "%.2f".format(cfg.printCorrection), note = "往右把偏色收到中性") {
                    TickerSlider(cfg.printCorrection, { onCfg(cfg.copy(printCorrection = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("黑点", "%.2f".format(cfg.blackPoint), note = "把黑抬成灰") {
                    TickerSlider(cfg.blackPoint, { onCfg(cfg.copy(blackPoint = it)) }, {}, 0.0f..0.5f, 0.01f, 0.1f, reduceMotion, 0.0f)
                }
                ParamBlock("白点", "%.2f".format(cfg.whitePoint), note = "把白压暗，留高光余量") {
                    TickerSlider(cfg.whitePoint, { onCfg(cfg.copy(whitePoint = it)) }, {}, 0.5f..1.0f, 0.01f, 0.1f, reduceMotion, 1.0f)
                }
                if (cfg.mediumId == "screen") {
                    ChoiceRow("数字参考风格", listOf("" to "自动色阶", "graded-print" to "分级印相", "reference-exposure" to "参考曝光"), cfg.digitalRef) { onCfg(cfg.copy(digitalRef = it)) }
                }
            }
            "colour" -> Column(Modifier.fillMaxWidth()) {
                SectionLabel("基础")
                ParamBlock("饱和度", "%.2f".format(cfg.saturation), note = "1 是原样") {
                    TickerSlider(cfg.saturation, { onCfg(cfg.copy(saturation = it)) }, {}, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("鲜艳度", "%+.2f".format(cfg.vibrance), note = "只动低饱和的地方") {
                    TickerSlider(cfg.vibrance, { onCfg(cfg.copy(vibrance = it)) }, {}, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("色温", "%+.2f".format(cfg.warmth), note = "往右暖，往左冷") {
                    TickerSlider(cfg.warmth, { onCfg(cfg.copy(warmth = it)) }, {}, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("色调", "%+.2f".format(cfg.tint), note = "往右品红，往左绿") {
                    TickerSlider(cfg.tint, { onCfg(cfg.copy(tint = it)) }, {}, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                SectionLabel("乳剂")
                ParamBlock("层间抑制", "%.2f".format(cfg.couplers), note = "乳剂层之间的串扰") {
                    TickerSlider(cfg.couplers, { onCfg(cfg.copy(couplers = it)) }, {}, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                SectionLabel("分级")
                ParamBlock("分级 · 提升", "%+.2f".format(cfg.gradeLift), note = "暗部染色") {
                    TickerSlider(cfg.gradeLift, { onCfg(cfg.copy(gradeLift = it)) }, {}, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("分级 · 增益", "%+.2f".format(cfg.gradeGain), note = "高光染色") {
                    TickerSlider(cfg.gradeGain, { onCfg(cfg.copy(gradeGain = it)) }, {}, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ChoiceRow("分级作用域", listOf("light" to "线性光", "encoded" to "编码信号"), if (cfg.gradeEncoded) "encoded" else "light") { onCfg(cfg.copy(gradeEncoded = it == "encoded")) }
            }
            "film" -> Column(Modifier.fillMaxWidth()) {
                SectionLabel("推拉显影")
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
                ChoiceRow("", pushOpts, pushCur) { onCfg(cfg.copy(pushStops = it.toFloat())) }
                SectionLabel("时间与老化")
                ParamBlock("相机预闪", "%.3f".format(cfg.preflash), note = "拍时的预闪，抬暗部") {
                    TickerSlider(cfg.preflash, { onCfg(cfg.copy(preflash = it)) }, {}, 0.0f..0.25f, 0.005f, 0.05f, reduceMotion, 0.0f)
                }
                ParamBlock("过期", "%.0f 年".format(cfg.expiredYears), note = "速度损失加灰雾") {
                    TickerSlider(cfg.expiredYears, { onCfg(cfg.copy(expiredYears = it)) }, {}, 0.0f..20.0f, 1.0f, 5.0f, reduceMotion, 0.0f)
                }
                ParamBlock("漂白", "%.2f".format(cfg.bleach), note = "留银：反差更高，颜色更淡") {
                    TickerSlider(cfg.bleach, { onCfg(cfg.copy(bleach = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                    ToggleRow("目标色调", "按区域分配影调；关掉改为逐像素", cfg.localTone, { onCfg(cfg.copy(localTone = it)) })
                }
            }
            "grain" -> Column(Modifier.fillMaxWidth()) {
                SectionLabel("总量")
                ParamBlock("颗粒强度", "%.2f".format(cfg.grain), note = "总量") {
                    TickerSlider(cfg.grain, { onCfg(cfg.copy(grain = it)) }, {}, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("颗粒大小", "%.2f".format(cfg.grainSize), note = "团块粗细") {
                    TickerSlider(cfg.grainSize, { onCfg(cfg.copy(grainSize = it)) }, {}, 0.5f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                    ToggleRow("真胶片颗粒", "打开后彩色颗粒/扫描柔度/三层分量才有效", cfg.filmGrain, { onCfg(cfg.copy(filmGrain = it)) })
                }
                SectionLabel("真胶片颗粒（需开启）")
                ParamBlock("彩色颗粒", "%.2f".format(cfg.grainColour), note = "只对真胶片颗粒有效") {
                    TickerSlider(cfg.grainColour, { onCfg(cfg.copy(grainColour = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("扫描柔度", "%.2f".format(cfg.grainSoft), note = "只对真胶片颗粒有效") {
                    TickerSlider(cfg.grainSoft, { onCfg(cfg.copy(grainSoft = it)) }, {}, 0.5f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("红层颗粒", "%.2f".format(cfg.grainR), note = "只对真胶片颗粒有效") {
                    TickerSlider(cfg.grainR, { onCfg(cfg.copy(grainR = it)) }, {}, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("绿层颗粒", "%.2f".format(cfg.grainG), note = "只对真胶片颗粒有效") {
                    TickerSlider(cfg.grainG, { onCfg(cfg.copy(grainG = it)) }, {}, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("蓝层颗粒", "%.2f".format(cfg.grainB), note = "只对真胶片颗粒有效") {
                    TickerSlider(cfg.grainB, { onCfg(cfg.copy(grainB = it)) }, {}, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                SectionLabel("不匀")
                ParamBlock("颗粒不匀", "%.2f".format(cfg.mottle), note = "团簇起伏") {
                    TickerSlider(cfg.mottle, { onCfg(cfg.copy(mottle = it)) }, {}, 0.0f..0.9f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
            }
            "halo" -> Column(Modifier.fillMaxWidth()) {
                SectionLabel("光晕")
                ParamBlock("光晕", "%.2f".format(cfg.halation), note = "强光在片基里回弹") {
                    TickerSlider(cfg.halation, { onCfg(cfg.copy(halation = it)) }, {}, 0.0f..4.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                }
                ParamBlock("光晕颜色", "%.2f".format(cfg.halationColour), note = "") {
                    TickerSlider(cfg.halationColour, { onCfg(cfg.copy(halationColour = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                SectionLabel("乳剂层扩散")
                ParamBlock("层间扩散", "%.2f".format(cfg.couplerReach), note = "") {
                    TickerSlider(cfg.couplerReach, { onCfg(cfg.copy(couplerReach = it)) }, {}, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                }
                ParamBlock("红–绿扩散", "%.2f".format(cfg.couplerRG), note = "") {
                    TickerSlider(cfg.couplerRG, { onCfg(cfg.copy(couplerRG = it)) }, {}, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                }
                ParamBlock("绿–蓝扩散", "%.2f".format(cfg.couplerGB), note = "") {
                    TickerSlider(cfg.couplerGB, { onCfg(cfg.copy(couplerGB = it)) }, {}, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                }
                ParamBlock("边缘对比", "%.2f".format(cfg.couplerSelf), note = "") {
                    TickerSlider(cfg.couplerSelf, { onCfg(cfg.copy(couplerSelf = it)) }, {}, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                }
            }
            "lens" -> Column(Modifier.fillMaxWidth()) {
                SectionLabel("镜头")
                ParamBlock("色边", "%.2f".format(cfg.fringe), note = "高反差边缘的色散") {
                    TickerSlider(cfg.fringe, { onCfg(cfg.copy(fringe = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("色边半径", "%.0f".format(cfg.fringeRadius), note = "单位微米，要大过层间扩散") {
                    TickerSlider(cfg.fringeRadius, { onCfg(cfg.copy(fringeRadius = it)) }, {}, 20.0f..300.0f, 5.0f, 20.0f, reduceMotion, 100.0f)
                }
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                    ToggleRow("聚光放大机", "聚光对比更硬、颗粒更露；关闭是彩扩机漫射光", cfg.condenser, { onCfg(cfg.copy(condenser = it)) })
                }
            }
            "paper" -> Column(Modifier.fillMaxWidth()) {
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                    ToggleRow("光学印片机", "打开后灯温、滤镜与三色光合才生效", cfg.printer, { onCfg(cfg.copy(printer = it)) })
                }
                SectionLabel("印片机")
                ParamBlock("印片灯温", "%.0f K".format(cfg.printerLamp), note = "3200 是默认") {
                    TickerSlider(cfg.printerLamp, { onCfg(cfg.copy(printerLamp = it)) }, {}, 2800.0f..3600.0f, 10.0f, 100.0f, reduceMotion, 3200.0f)
                }
                ParamBlock("洋红滤镜", "%.2f".format(cfg.printerM), note = "加洋红让画面偏绿") {
                    TickerSlider(cfg.printerM, { onCfg(cfg.copy(printerM = it)) }, {}, 0.0f..1.2f, 0.02f, 0.1f, reduceMotion, 0.4f)
                }
                ParamBlock("黄滤镜", "%.2f".format(cfg.printerY), note = "加黄让画面偏蓝") {
                    TickerSlider(cfg.printerY, { onCfg(cfg.copy(printerY = it)) }, {}, 0.0f..1.2f, 0.02f, 0.1f, reduceMotion, 0.5f)
                }
                ParamBlock("印片曝光", "%+.1f".format(cfg.printerEv), note = "相纸整体曝光") {
                    TickerSlider(cfg.printerEv, { onCfg(cfg.copy(printerEv = it)) }, {}, -6.0f..6.0f, 0.1f, 1.0f, reduceMotion, 0.0f)
                }
                ParamBlock("红光合", "%.0f".format(cfg.printerR), note = "电影正片用，25 是瞄准值") {
                    TickerSlider(cfg.printerR, { onCfg(cfg.copy(printerR = it)) }, {}, 1.0f..50.0f, 1.0f, 5.0f, reduceMotion, 25.0f)
                }
                ParamBlock("绿光合", "%.0f".format(cfg.printerG), note = "") {
                    TickerSlider(cfg.printerG, { onCfg(cfg.copy(printerG = it)) }, {}, 1.0f..50.0f, 1.0f, 5.0f, reduceMotion, 25.0f)
                }
                ParamBlock("蓝光合", "%.0f".format(cfg.printerB), note = "") {
                    TickerSlider(cfg.printerB, { onCfg(cfg.copy(printerB = it)) }, {}, 1.0f..50.0f, 1.0f, 5.0f, reduceMotion, 25.0f)
                }
                SectionLabel("预闪")
                ParamBlock("印片预闪", "%.3f".format(cfg.printerPreflash), note = "整体预闪，抬暗部") {
                    TickerSlider(cfg.printerPreflash, { onCfg(cfg.copy(printerPreflash = it)) }, {}, 0.0f..0.1f, 0.005f, 0.02f, reduceMotion, 0.0f)
                }
                SectionLabel("观察光源")
                Spacer(Modifier.height(2.dp))
                ChoiceRow("" , listOf("" to "参考（D50）", "d65" to "日光", "tungsten" to "钨丝"), cfg.printLight) { onCfg(cfg.copy(printLight = it)) }
            }
            "view" -> Column(Modifier.fillMaxWidth()) {
                SectionLabel("白平衡")
                ParamBlock("色温", "%+.0f".format(cfg.vTemp), note = "") {
                    TickerSlider(cfg.vTemp, { onCfg(cfg.copy(vTemp = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("色调", "%+.0f".format(cfg.vTint), note = "") {
                    TickerSlider(cfg.vTint, { onCfg(cfg.copy(vTint = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                SectionLabel("影调")
                ParamBlock("曝光", "%+.2f".format(cfg.vExp), note = "") {
                    TickerSlider(cfg.vExp, { onCfg(cfg.copy(vExp = it)) }, {}, -3.0f..3.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                }
                ParamBlock("对比度", "%+.0f".format(cfg.vCon), note = "") {
                    TickerSlider(cfg.vCon, { onCfg(cfg.copy(vCon = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("亮度", "%+.0f".format(cfg.vBri), note = "") {
                    TickerSlider(cfg.vBri, { onCfg(cfg.copy(vBri = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("高光", "%+.0f".format(cfg.vHi), note = "") {
                    TickerSlider(cfg.vHi, { onCfg(cfg.copy(vHi = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("阴影", "%+.0f".format(cfg.vSh), note = "") {
                    TickerSlider(cfg.vSh, { onCfg(cfg.copy(vSh = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("黑色色阶", "%.0f".format(cfg.vBlk), note = "") {
                    TickerSlider(cfg.vBlk, { onCfg(cfg.copy(vBlk = it)) }, {}, 0.0f..50.0f, 1.0f, 5.0f, reduceMotion, 0.0f)
                }
                ParamBlock("白色色阶", "%.0f".format(cfg.vWht), note = "") {
                    TickerSlider(cfg.vWht, { onCfg(cfg.copy(vWht = it)) }, {}, 0.0f..50.0f, 1.0f, 5.0f, reduceMotion, 0.0f)
                }
                SectionLabel("色彩")
                ParamBlock("饱和度", "%+.0f".format(cfg.vSat), note = "") {
                    TickerSlider(cfg.vSat, { onCfg(cfg.copy(vSat = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                SectionLabel("细节")
                ParamBlock("暗角", "%.0f".format(cfg.vVig), note = "") {
                    TickerSlider(cfg.vVig, { onCfg(cfg.copy(vVig = it)) }, {}, 0.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("锐化", "%.0f".format(cfg.vSharp), note = "") {
                    TickerSlider(cfg.vSharp, { onCfg(cfg.copy(vSharp = it)) }, {}, 0.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("纹理", "%.0f".format(cfg.vTex), note = "") {
                    TickerSlider(cfg.vTex, { onCfg(cfg.copy(vTex = it)) }, {}, 0.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
            }
            "frame" -> Column(Modifier.fillMaxWidth()) {
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                    ToggleRow("片边（引擎一材料）", "135 / 120 的十个片门走这条；和下面的「印刷边框」二选一", cfg.rebateOn, { onCfg(cfg.copy(rebateOn = it)) })
                }
                SectionLabel("片边 · 引擎一材料")
                if (cfg.rebateOn) {
                    ParamBlock("片基雾", "%.2f".format(cfg.rebateFog), note = "片基本身的灰雾；0 透明，越大越脏") {
                        TickerSlider(cfg.rebateFog, { onCfg(cfg.copy(rebateFog = it)) }, {}, 0.0f..4.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                    }
                    ParamBlock("漏光", "%.2f".format(cfg.rebateLeaks), note = "卷轴漏进来的光，从片边渗向画面") {
                        TickerSlider(cfg.rebateLeaks, { onCfg(cfg.copy(rebateLeaks = it)) }, {}, 0.0f..4.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                    }
                    ParamBlock("片边张数", "%.0f".format(cfg.rebateFrameNo), note = "0 = 按帧种子随机") {
                        TickerSlider(cfg.rebateFrameNo, { onCfg(cfg.copy(rebateFrameNo = it)) }, {}, 0.0f..99.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                    }
                    ParamBlock("片边种子", "%.0f".format(cfg.rebateCamSeed), note = "同一卷的片边文字") {
                        TickerSlider(cfg.rebateCamSeed, { onCfg(cfg.copy(rebateCamSeed = it)) }, {}, 1.0f..999.0f, 1.0f, 10.0f, reduceMotion, 1.0f)
                    }
                    ParamBlock("帧种子", "%.0f".format(cfg.rebateFrameSeed), note = "张数 / 漏光的随机源") {
                        TickerSlider(cfg.rebateFrameSeed, { onCfg(cfg.copy(rebateFrameSeed = it)) }, {}, 1.0f..999.0f, 1.0f, 10.0f, reduceMotion, 1.0f)
                    }
                }
                if (cfg.rebateOn) {
                    ChoiceRow("片门格式", listOf("135" to "135 · 36×24", "135_half" to "135 半格", "135_xpan" to "135 · XPan", "120_645" to "120 · 6×4.5", "120_6x6" to "120 · 6×6", "120_6x7" to "120 · 6×7", "120_6x8" to "120 · 6×8", "120_6x9" to "120 · 6×9", "120_6x12" to "120 · 6×12", "120_6x17" to "120 · 6×17"), cfg.rebateFormat) { onCfg(cfg.copy(rebateFormat = it)) }
                    ChoiceRow("片夹", listOf("none" to "无片夹", "black" to "黑色片夹", "open" to "开放"), cfg.rebateCarrier) { onCfg(cfg.copy(rebateCarrier = it)) }
                }
                SectionLabel("印刷边框")
                ChoiceRow("", listOf("none" to "不印边框", "film" to "胶片边 · 底片", "film-positive" to "胶片边 · 正像", "slide-mount" to "幻灯卡纸 2×2", "paper-4x6" to "相纸 4×6", "paper-5x7" to "相纸 5×7", "paper-8x10" to "相纸 8×10", "paper-5x5" to "相纸 5×5", "carrier" to "片夹边 · 暗房", "emulsion" to "乳剂边 · 片门外", "white-mount" to "白色留白", "black-mount" to "黑色留白", "social-square" to "方形画布 1:1", "social-portrait" to "竖版 4:5", "social-story" to "故事 9:16"), cfg.printFrame, 2) { onCfg(cfg.copy(printFrame = it)) }
                SectionLabel("片框规格（印刷胶片边用）")
                ChoiceRow("", listOf("super35" to "Super 35", "16mm" to "16 mm", "super8" to "Super 8", "4x5" to "4×5", "instax-mini" to "Instax Mini", "instax-square" to "Instax Square", "instax-wide" to "Instax Wide"), cfg.printFrameGate) { onCfg(cfg.copy(printFrameGate = it)) }
                SectionLabel("相机与帧数")
                ChoiceRow("相机", listOf("panoramic" to "135 / 全景相机", "mediumFormatBack" to "中画幅后背"), cfg.pfCamera) { onCfg(cfg.copy(pfCamera = it)) }
                ParamBlock("帧数", "%.0f 格".format(cfg.pfFrames), note = "胶片边占几格") {
                    TickerSlider(cfg.pfFrames, { onCfg(cfg.copy(pfFrames = it)) }, {}, 1f..4f, 1f, 1f, reduceMotion, 1f)
                }
                SectionLabel("纸边与取景")
                ParamBlock("纸边宽", "%.1f mm".format(cfg.pfMargin), note = "相纸 / 片夹留白（毫米）") {
                    TickerSlider(cfg.pfMargin, { onCfg(cfg.copy(pfMargin = it)) }, {}, 0.5f..20.0f, 0.5f, 2.0f, reduceMotion, 3.0f)
                }
                ParamBlock("取景 左右", "%+.2f".format(cfg.pfFx), note = "画面在片门里左右挪") {
                    TickerSlider(cfg.pfFx, { onCfg(cfg.copy(pfFx = it)) }, {}, -1.0f..1.0f, 0.01f, 0.1f, reduceMotion, 0.0f)
                }
                ParamBlock("取景 上下", "%+.2f".format(cfg.pfFy), note = "画面在片门里上下挪") {
                    TickerSlider(cfg.pfFy, { onCfg(cfg.copy(pfFy = it)) }, {}, -1.0f..1.0f, 0.01f, 0.1f, reduceMotion, 0.0f)
                }
                SectionLabel("片幅尺度")
                ChoiceRow("", listOf("0" to "不指定", "24.13" to "135 · 24.1 mm", "56" to "120 · 56 mm", "120" to "4×5 · 120 mm"), if (cfg.gaugeMm <= 0f) "0" else "%.2f".format(cfg.gaugeMm)) { onCfg(cfg.copy(gaugeMm = it.toFloat())) }
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                    ToggleRow("厂印文字", "片边上的卷名 / 张数（官方表里有的才画）", cfg.edgeText, { onCfg(cfg.copy(edgeText = it)) })
                }
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                    ToggleRow("日期水印", "上游 DATE BACK：有片边时印在片上，无片边时印在画面角上", cfg.dateOn, { onCfg(cfg.copy(dateOn = it)) })
                }
                SectionLabel("日期水印 · 文字与版式")
                if (cfg.dateOn) {
                    ChoiceRow("日期位置", listOf("frame" to "画面内", "rebate" to "片边"), cfg.datePlacement) { onCfg(cfg.copy(datePlacement = it)) }
                    ChoiceRow("日期角位", listOf("br" to "右下", "bl" to "左下", "tr" to "右上", "tl" to "左上"), cfg.dateCorner) { onCfg(cfg.copy(dateCorner = it)) }
                    ChoiceRow("日期样式", listOf("lcd" to "LCD 七段", "dots" to "点阵 dots", "data" to "拍摄数据 data"), cfg.dateStyle) { onCfg(cfg.copy(dateStyle = it)) }
                    DvTextRow("日期文字", cfg.dateText, "留空 = 自动取拍摄日或今天") { onCfg(cfg.copy(dateText = it)) }
                }
                SectionLabel("日期水印 · 字高与内边距")
                if (cfg.dateOn) {
                    ParamBlock("日期大小", "%.2f".format(cfg.dateSize), note = "相对该样式字高，1 是标准") {
                        TickerSlider(cfg.dateSize, { onCfg(cfg.copy(dateSize = it)) }, {}, 0.4f..8.0f, 0.1f, 0.5f, reduceMotion, 1.0f)
                    }
                    ParamBlock("左右内边距", "%.1f mm".format(cfg.dateInsetX), note = "字到片门左右边的距离") {
                        TickerSlider(cfg.dateInsetX, { onCfg(cfg.copy(dateInsetX = it)) }, {}, 0.0f..200.0f, 1.0f, 10.0f, reduceMotion, 3.0f)
                    }
                    ParamBlock("上下内边距", "%.1f mm".format(cfg.dateInsetY), note = "字到片门上下边的距离") {
                        TickerSlider(cfg.dateInsetY, { onCfg(cfg.copy(dateInsetY = it)) }, {}, 0.0f..200.0f, 1.0f, 10.0f, reduceMotion, 2.4f)
                    }
                }
            }
            "sptv" -> Column(Modifier.fillMaxWidth()) {
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                    ToggleRow("SPTV 趣味水印", "上游广电新闻水印整层；叠在成片上，不改画面与边框", cfg.sptvOn, { onCfg(cfg.copy(sptvOn = it)) })
                }
                SectionLabel("01 一键文案预设")
                ChoiceRow("", listOf("classic" to "经典联播", "spektralab" to "SpektraLab", "citywalk" to "城市漫游"), cfg.sptvPreset) { onCfg(cfg.applySptvPreset(it)) }
                SectionLabel("02 矢量台标")
                ParamBlock("水印不透明度", "%.2f".format(cfg.sptvAlpha), note = "整层叠在成片上的透明度") {
                    TickerSlider(cfg.sptvAlpha, { onCfg(cfg.copy(sptvAlpha = it)) }, {}, 0.5f..1.0f, 0.01f, 0.05f, reduceMotion, 0.93f)
                }
                ParamBlock("水印大小", "%.2f".format(cfg.sptvScale), note = "按画面宽度归一的整体缩放") {
                    TickerSlider(cfg.sptvScale, { onCfg(cfg.copy(sptvScale = it)) }, {}, 0.75f..1.3f, 0.01f, 0.05f, reduceMotion, 1.0f)
                }
                ChoiceRow("台标风格", listOf("classic" to "经典双线", "hd" to "高清透亮", "redp" to "实心红P"), cfg.sptvStyle) { onCfg(cfg.copy(sptvStyle = it)) }
                ChoiceRow("双线壁厚", listOf("thin" to "纤细", "standard" to "标准", "bold" to "加粗"), cfg.sptvWall) { onCfg(cfg.copy(sptvWall = it)) }
                SectionLabel("03 水印模块")
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp)) {
                    ToggleRow("台标 SPTV", "左上角手绘双线台标 + 频道胶囊 + 栏目", cfg.sptvBug, { onCfg(cfg.copy(sptvBug = it)) })
                }
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp)) {
                    ToggleRow("直播角标", "右上角蓝红直播胶囊", cfg.sptvLive, { onCfg(cfg.copy(sptvLive = it)) })
                }
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp)) {
                    ToggleRow("底部新闻条", "栏目 / 标题 / 跑马灯", cfg.sptvBar, { onCfg(cfg.copy(sptvBar = it)) })
                }
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp)) {
                    ToggleRow("广电质感融合", "底栏做轻微 1080p 柔化", cfg.sptvBroadcast, { onCfg(cfg.copy(sptvBroadcast = it)) })
                }
                SectionLabel("04 文案内容")
                DvTextRow("频道号", cfg.sptvChannel, "胶囊里的数字，如 13") { onCfg(cfg.copy(sptvChannel = it)) }
                DvTextRow("栏目", cfg.sptvSub, "台标下方的短词") { onCfg(cfg.copy(sptvSub = it)) }
                DvTextRow("直播角标", cfg.sptvLiveText, "右上角，留空 = 不画") { onCfg(cfg.copy(sptvLiveText = it)) }
                DvTextRow("时间", cfg.sptvTime, "底栏红色块") { onCfg(cfg.copy(sptvTime = it)) }
                DvTextRow("分类", cfg.sptvCat, "底栏紫色导航条") { onCfg(cfg.copy(sptvCat = it)) }
                DvTextRow("主标题", cfg.sptvHeadline, "底栏白色标题") { onCfg(cfg.copy(sptvHeadline = it)) }
                DvTextRow("跑马灯", cfg.sptvTicker, "底栏深蓝滚动文字") { onCfg(cfg.copy(sptvTicker = it)) }
                DvTextRow("右下辅助文字", cfg.sptvMore, "跑马灯右侧") { onCfg(cfg.copy(sptvMore = it)) }
                DvTextRow("节目中文", cfg.sptvProgZh, "地球模块") { onCfg(cfg.copy(sptvProgZh = it)) }
                DvTextRow("节目英文", cfg.sptvProgEn, "地球模块第二行") { onCfg(cfg.copy(sptvProgEn = it)) }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}


@Composable
private fun SectionLabel(text: String) {
    Column(Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 10.dp, bottom = 2.dp)) {
        Text(text.uppercase(), color = Dv.label3, fontSize = 10.5.sp, letterSpacing = 0.8.sp)
        Spacer(Modifier.height(3.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Dv.label3.copy(alpha = 0.10f)))
    }
}

@Composable
private fun ChoiceRow(title: String, options: List<Pair<String, String>>, current: String, columns: Int = 3, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
        if (title.isNotEmpty()) {
            Text(title, color = Dv.label2, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
        }
        options.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { (k, l) ->
                    Box(Modifier.weight(1f)) { DvChip(l, current == k, { onPick(k) }, size = 11) }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, note: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Dv.label1, fontSize = 13.sp)
            Text(note, color = Dv.label3, fontSize = 10.5.sp, lineHeight = 14.sp)
        }
        Spacer(Modifier.width(8.dp))
        val shape = RoundedCornerShape(10.dp)
        Box(
            Modifier.clip(shape)
                .background(if (on) Dv.accent.copy(alpha = 0.16f) else Color.Transparent)
                .border(0.8.dp, if (on) Dv.accent.copy(alpha = 0.55f) else Dv.label3.copy(alpha = 0.25f), shape)
                .iosTap(pressDim = 0.72f) { onChange(!on) }
                .padding(horizontal = 12.dp, vertical = 5.dp)
        ) {
            Text(if (on) "开" else "关", color = if (on) Dv.accent else Dv.label3, fontSize = 11.sp)
        }
    }
}

@Composable
private fun DvTextRow(label: String, value: String, placeholder: String, onChange: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember(value) { mutableStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
        Text(label, color = Dv.label2, fontSize = 12.sp)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Dv.root.copy(alpha = 0.7f))
            .border(0.8.dp, Dv.label3.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            .iosTap { editing = !editing }.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(if (value.isEmpty()) placeholder else value, color = if (value.isEmpty()) Dv.label3 else Dv.label1,
                fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (editing) {
            Spacer(Modifier.height(4.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Dv.root.copy(alpha = 0.9f))
                .border(0.8.dp, Dv.accent.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp)) {
                androidx.compose.foundation.text.BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = Dv.label1, fontSize = 12.sp),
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
            Text(name, color = Dv.label2, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp)
            Spacer(Modifier.width(6.dp))
            Text("${list.size}", color = Dv.label3, fontSize = 10.5.sp)
            Spacer(Modifier.weight(1f))
            Box(Modifier.fillMaxWidth(0.55f).height(1.dp).background(Dv.label3.copy(alpha = 0.12f)))
        }
        list.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { f -> FilmCard(f, f.id == currentId, Modifier.weight(1f)) { onPick(f) } }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun FilmCard(f: FotuFilm.Stock, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val border = if (selected) Dv.accent.copy(alpha = 0.55f) else Dv.label3.copy(alpha = 0.16f)
    val bg = if (selected) Dv.accent.copy(alpha = 0.12f) else Color.Transparent
    val nameColor = if (selected) Dv.accent else Dv.label1
    val shape = RoundedCornerShape(10.dp)
    Column(modifier.clip(shape).background(bg).border(0.8.dp, border, shape).iosTap(pressDim = 0.72f) { onClick() }
        .padding(horizontal = 12.dp, vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(f.name, color = nameColor, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            val kind = f.kindMark()
            if (kind.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(kind, color = if (selected) Dv.accent else Dv.label3, fontSize = 9.sp, letterSpacing = 0.3.sp)
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(f.brand, color = Dv.label3, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MediumGroup(name: String, note: String, items: List<String>, current: String, onPick: (String) -> Unit) {
    if (items.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = Dv.label2, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp)
            Spacer(Modifier.width(8.dp))
            Text(note, color = Dv.label3, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        items.forEach { m ->
            val selected = m == current
            val shape = RoundedCornerShape(10.dp)
            Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 2.dp).clip(shape)
                .background(if (selected) Dv.accent.copy(alpha = 0.12f) else Color.Transparent)
                .border(0.8.dp, if (selected) Dv.accent.copy(alpha = 0.55f) else Dv.label3.copy(alpha = 0.14f), shape)
                .iosTap(pressDim = 0.72f) { onPick(m) }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(FotufilmEngine.mediumLabel(m), color = if (selected) Dv.accent else Dv.label1, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(2.dp))
                    Text(FotufilmEngine.mediumNote(m), color = Dv.label3, fontSize = 10.5.sp, lineHeight = 14.sp)
                }
                if (selected) Text("已选", color = Dv.accent, fontSize = 10.5.sp, letterSpacing = 0.4.sp)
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
