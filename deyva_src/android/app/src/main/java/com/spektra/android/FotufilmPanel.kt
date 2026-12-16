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

/**
 * FotoFilm 面板（r171.9.35）。
 *
 * 控件表照搬上游的七页设计（影调 / 色彩 / 胶片 / 颗粒 / 光晕 / 镜头 / 相纸），
 * 每个滑杆的区间、默认值、步长与它一致；另外加了 胶片 / 介质 两页。
 */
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
    val pushStops: Float = 0.0f,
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
    val flare: Float = 0.0f,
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
    val filmStrength: Float = 1.0f,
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
    val filmGrain: Boolean = false,
    val condenser: Boolean = false,
    val printer: Boolean = false,
    val localTone: Boolean = true,
    val printLight: String = "",   // "" 参考 / d65 / tungsten
    val digitalRef: String = "",   // "" 自动色阶 / graded-print / reference-exposure
    val printFrame: String = "none",
    val printFrameGate: String = "135",
    val gaugeMm: Float = 0f,
)

/** 胶片清单门面：数据来自 `assets/fotufilm/catalog.txt`（47 行随包走）。 */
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

@Composable
fun FotufilmPanel(
    cfg: FotufilmCfg,
    onCfg: (FotufilmCfg) -> Unit,
    available: Boolean,
    unavailableReason: String?,
    reduceMotion: Boolean,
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
                Text(stock?.name ?: "未安装", color = Dv.label1, fontSize = Dv.Type.title.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(FotufilmEngine.mediumLabel(cfg.mediumId) + (stock?.kindMark()?.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""), color = Dv.label3, fontSize = 11.sp)
            }
            Text(if (available) "FotoFilm" else "未安装", color = if (available) Dv.green else Dv.red, fontSize = 11.sp, letterSpacing = 0.4.sp)
        }
        Hairline(alpha = 0.06f)

        // 九个页签：横向可滚，避免九格平分到看不清字。
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            listOf("films" to "胶片", "media" to "介质", "tone" to "影调", "colour" to "色彩", "film" to "冲洗", "grain" to "颗粒", "halo" to "光晕", "lens" to "镜头", "paper" to "相纸", "view" to "光学", "frame" to "边框").forEach { (key, label) ->
                val on = tab == key
                Column(Modifier.iosTap(pressDim = 0.72f) { tab = key }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(label, color = if (on) Dv.accent else Dv.label3, fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.width(16.dp).height(2.dp).background(if (on) Dv.accent else Color.Transparent))
                }
            }
        }
        Hairline(alpha = 0.04f)

        if (!available) {
            Text(unavailableReason ?: "FotoFilm 引擎未安装。", color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 8.dp))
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
                Text("高光/阴影是印相曲线两端；提暗部/收高光/印相校正作用在更细的层次上。", color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp))
                ParamBlock("曝光", "%+.2f 档".format(cfg.exposureEv), note = "exposureEv") {
                    TickerSlider(cfg.exposureEv, { onCfg(cfg.copy(exposureEv = it)) }, {}, -2.0f..2.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                }
                ParamBlock("高光", "%+.2f".format(cfg.highlights), note = "highlights") {
                    TickerSlider(cfg.highlights, { onCfg(cfg.copy(highlights = it)) }, {}, -1.0f..1.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                }
                ParamBlock("阴影", "%+.2f".format(cfg.shadows), note = "shadows") {
                    TickerSlider(cfg.shadows, { onCfg(cfg.copy(shadows = it)) }, {}, -1.0f..1.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                }
                ParamBlock("提暗部", "%.2f".format(cfg.shadowDetail), note = "shadowDetail") {
                    TickerSlider(cfg.shadowDetail, { onCfg(cfg.copy(shadowDetail = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("收高光", "%.2f".format(cfg.highlightDetail), note = "highlightDetail") {
                    TickerSlider(cfg.highlightDetail, { onCfg(cfg.copy(highlightDetail = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("印相校正", "%.2f".format(cfg.printCorrection), note = "printCorrection") {
                    TickerSlider(cfg.printCorrection, { onCfg(cfg.copy(printCorrection = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("黑点", "%.2f".format(cfg.blackPoint), note = "blackPoint") {
                    TickerSlider(cfg.blackPoint, { onCfg(cfg.copy(blackPoint = it)) }, {}, 0.0f..0.5f, 0.01f, 0.1f, reduceMotion, 0.0f)
                }
                ParamBlock("白点", "%.2f".format(cfg.whitePoint), note = "whitePoint") {
                    TickerSlider(cfg.whitePoint, { onCfg(cfg.copy(whitePoint = it)) }, {}, 0.5f..1.0f, 0.01f, 0.1f, reduceMotion, 1.0f)
                }
            }
            "colour" -> Column(Modifier.fillMaxWidth()) {
                Text("饱和度 1 是原样；层间抑制是胶片乳剂层之间的化学串扰；分级是印片的提升/增益。", color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp))
                ParamBlock("饱和度", "%.2f".format(cfg.saturation), note = "saturation") {
                    TickerSlider(cfg.saturation, { onCfg(cfg.copy(saturation = it)) }, {}, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("鲜艳度", "%+.2f".format(cfg.vibrance), note = "vibrance") {
                    TickerSlider(cfg.vibrance, { onCfg(cfg.copy(vibrance = it)) }, {}, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("色温", "%+.2f".format(cfg.warmth), note = "warmth") {
                    TickerSlider(cfg.warmth, { onCfg(cfg.copy(warmth = it)) }, {}, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("色调", "%+.2f".format(cfg.tint), note = "tint") {
                    TickerSlider(cfg.tint, { onCfg(cfg.copy(tint = it)) }, {}, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("层间抑制", "%.2f".format(cfg.couplers), note = "couplers") {
                    TickerSlider(cfg.couplers, { onCfg(cfg.copy(couplers = it)) }, {}, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("分级·提升", "%+.2f".format(cfg.gradeLift), note = "gradeLift") {
                    TickerSlider(cfg.gradeLift, { onCfg(cfg.copy(gradeLift = it)) }, {}, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("分级·增益", "%+.2f".format(cfg.gradeGain), note = "gradeGain") {
                    TickerSlider(cfg.gradeGain, { onCfg(cfg.copy(gradeGain = it)) }, {}, -1.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
            }
            "film" -> Column(Modifier.fillMaxWidth()) {
                Text("相机预闪 / 过期 / 漂白 / 推冲 —— 都是发生在冲洗之前或冲洗中的事。", color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp))
                ParamBlock("相机预闪", "%.3f".format(cfg.preflash), note = "preflash") {
                    TickerSlider(cfg.preflash, { onCfg(cfg.copy(preflash = it)) }, {}, 0.0f..0.25f, 0.005f, 0.05f, reduceMotion, 0.0f)
                }
                ParamBlock("过期", "%.0f 年".format(cfg.expiredYears), note = "expiredYears") {
                    TickerSlider(cfg.expiredYears, { onCfg(cfg.copy(expiredYears = it)) }, {}, 0.0f..20.0f, 1.0f, 5.0f, reduceMotion, 0.0f)
                }
                ParamBlock("漂白", "%.2f".format(cfg.bleach), note = "bleach") {
                    TickerSlider(cfg.bleach, { onCfg(cfg.copy(bleach = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("推冲", "%+.1f 档".format(cfg.pushStops), note = "pushStops") {
                    TickerSlider(cfg.pushStops, { onCfg(cfg.copy(pushStops = it)) }, {}, 0.0f..2.0f, 0.1f, 0.5f, reduceMotion, 0.0f)
                }
                ParamBlock("胶片强度", "%.2f".format(cfg.filmStrength), note = "filmStrength") {
                    TickerSlider(cfg.filmStrength, { onCfg(cfg.copy(filmStrength = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                    ToggleRow("局部色调", "按画面区域分配影调；关掉后改为逐像素（发 lct:0）", cfg.localTone, { onCfg(cfg.copy(localTone = it)) })
                }
            }
            "grain" -> Column(Modifier.fillMaxWidth()) {
                Text("颗粒总量、大小与三层分量；开了「真胶片颗粒」后，彩色颗粒/扫描柔度/三层分量才生效。", color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp))
                ParamBlock("颗粒强度", "%.2f".format(cfg.grain), note = "grain") {
                    TickerSlider(cfg.grain, { onCfg(cfg.copy(grain = it)) }, {}, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("颗粒大小", "%.2f".format(cfg.grainSize), note = "grainSize") {
                    TickerSlider(cfg.grainSize, { onCfg(cfg.copy(grainSize = it)) }, {}, 0.5f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("彩色颗粒", "%.2f".format(cfg.grainColour), note = "grainColour") {
                    TickerSlider(cfg.grainColour, { onCfg(cfg.copy(grainColour = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("扫描柔度", "%.2f".format(cfg.grainSoft), note = "grainSoft") {
                    TickerSlider(cfg.grainSoft, { onCfg(cfg.copy(grainSoft = it)) }, {}, 0.5f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("红层颗粒", "%.2f".format(cfg.grainR), note = "grainR") {
                    TickerSlider(cfg.grainR, { onCfg(cfg.copy(grainR = it)) }, {}, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("绿层颗粒", "%.2f".format(cfg.grainG), note = "grainG") {
                    TickerSlider(cfg.grainG, { onCfg(cfg.copy(grainG = it)) }, {}, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("蓝层颗粒", "%.2f".format(cfg.grainB), note = "grainB") {
                    TickerSlider(cfg.grainB, { onCfg(cfg.copy(grainB = it)) }, {}, 0.0f..2.0f, 0.02f, 0.25f, reduceMotion, 1.0f)
                }
                ParamBlock("颗粒不匀", "%.2f".format(cfg.mottle), note = "mottle") {
                    TickerSlider(cfg.mottle, { onCfg(cfg.copy(mottle = it)) }, {}, 0.0f..0.9f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                    ToggleRow("真胶片颗粒", "彩色颗粒 / 扫描柔度 / 三层分量要开了它才有效", cfg.filmGrain, { onCfg(cfg.copy(filmGrain = it)) })
                }
            }
            "halo" -> Column(Modifier.fillMaxWidth()) {
                Text("光晕是强光在片基里回弹；层间扩散与边缘对比决定相邻乳剂层的互相影响。", color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp))
                ParamBlock("光晕", "%.2f".format(cfg.halation), note = "halation") {
                    TickerSlider(cfg.halation, { onCfg(cfg.copy(halation = it)) }, {}, 0.0f..4.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                }
                ParamBlock("光晕颜色", "%.2f".format(cfg.halationColour), note = "halationColour") {
                    TickerSlider(cfg.halationColour, { onCfg(cfg.copy(halationColour = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("层间扩散", "%.2f".format(cfg.couplerReach), note = "couplerReach") {
                    TickerSlider(cfg.couplerReach, { onCfg(cfg.copy(couplerReach = it)) }, {}, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                }
                ParamBlock("红–绿扩散", "%.2f".format(cfg.couplerRG), note = "couplerRG") {
                    TickerSlider(cfg.couplerRG, { onCfg(cfg.copy(couplerRG = it)) }, {}, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                }
                ParamBlock("绿–蓝扩散", "%.2f".format(cfg.couplerGB), note = "couplerGB") {
                    TickerSlider(cfg.couplerGB, { onCfg(cfg.copy(couplerGB = it)) }, {}, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                }
                ParamBlock("边缘对比", "%.2f".format(cfg.couplerSelf), note = "couplerSelf") {
                    TickerSlider(cfg.couplerSelf, { onCfg(cfg.copy(couplerSelf = it)) }, {}, 0.0f..3.0f, 0.05f, 0.5f, reduceMotion, 1.0f)
                }
            }
            "lens" -> Column(Modifier.fillMaxWidth()) {
                Text("眩光与色边发生在镜头与胶片之间；聚光/漫射是放大机的光源类型。", color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp))
                ParamBlock("眩光", "%.2f".format(cfg.flare), note = "flare") {
                    TickerSlider(cfg.flare, { onCfg(cfg.copy(flare = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("色边", "%.2f".format(cfg.fringe), note = "fringe") {
                    TickerSlider(cfg.fringe, { onCfg(cfg.copy(fringe = it)) }, {}, 0.0f..1.0f, 0.02f, 0.25f, reduceMotion, 0.0f)
                }
                ParamBlock("色边半径", "%.0f".format(cfg.fringeRadius), note = "fringeRadius") {
                    TickerSlider(cfg.fringeRadius, { onCfg(cfg.copy(fringeRadius = it)) }, {}, 20.0f..300.0f, 5.0f, 20.0f, reduceMotion, 100.0f)
                }
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                    ToggleRow("聚光放大机", "聚光对比更硬、颗粒更露；关闭是彩扩机的漫射光", cfg.condenser, { onCfg(cfg.copy(condenser = it)) })
                }
            }
            "paper" -> Column(Modifier.fillMaxWidth()) {
                Text("光学印片机打开后，灯温、滤镜与三色光合才参与成像。", color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp))
                ParamBlock("印片灯温", "%.0f K".format(cfg.printerLamp), note = "printerLamp") {
                    TickerSlider(cfg.printerLamp, { onCfg(cfg.copy(printerLamp = it)) }, {}, 2800.0f..3600.0f, 10.0f, 100.0f, reduceMotion, 3200.0f)
                }
                ParamBlock("洋红滤镜", "%.2f".format(cfg.printerM), note = "printerM") {
                    TickerSlider(cfg.printerM, { onCfg(cfg.copy(printerM = it)) }, {}, 0.0f..1.2f, 0.02f, 0.1f, reduceMotion, 0.4f)
                }
                ParamBlock("黄滤镜", "%.2f".format(cfg.printerY), note = "printerY") {
                    TickerSlider(cfg.printerY, { onCfg(cfg.copy(printerY = it)) }, {}, 0.0f..1.2f, 0.02f, 0.1f, reduceMotion, 0.5f)
                }
                ParamBlock("印片曝光", "%+.1f".format(cfg.printerEv), note = "printerEv") {
                    TickerSlider(cfg.printerEv, { onCfg(cfg.copy(printerEv = it)) }, {}, -6.0f..6.0f, 0.1f, 1.0f, reduceMotion, 0.0f)
                }
                ParamBlock("红光合", "%.0f".format(cfg.printerR), note = "printerR") {
                    TickerSlider(cfg.printerR, { onCfg(cfg.copy(printerR = it)) }, {}, 1.0f..50.0f, 1.0f, 5.0f, reduceMotion, 25.0f)
                }
                ParamBlock("绿光合", "%.0f".format(cfg.printerG), note = "printerG") {
                    TickerSlider(cfg.printerG, { onCfg(cfg.copy(printerG = it)) }, {}, 1.0f..50.0f, 1.0f, 5.0f, reduceMotion, 25.0f)
                }
                ParamBlock("蓝光合", "%.0f".format(cfg.printerB), note = "printerB") {
                    TickerSlider(cfg.printerB, { onCfg(cfg.copy(printerB = it)) }, {}, 1.0f..50.0f, 1.0f, 5.0f, reduceMotion, 25.0f)
                }
                ParamBlock("印片预闪", "%.3f".format(cfg.printerPreflash), note = "printerPreflash") {
                    TickerSlider(cfg.printerPreflash, { onCfg(cfg.copy(printerPreflash = it)) }, {}, 0.0f..0.1f, 0.005f, 0.02f, reduceMotion, 0.0f)
                }
                Box(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp)) {
                    ToggleRow("光学印片机", "打开后下面的灯温、滤镜与三色光合才生效", cfg.printer, { onCfg(cfg.copy(printer = it)) })
                }
                ChoiceRow("数字参考样式", listOf("" to "自动色阶", "graded-print" to "分级印相", "reference-exposure" to "参考曝光"), cfg.digitalRef) { onCfg(cfg.copy(digitalRef = it)) }
                Text("观察光源", color = Dv.label2, fontSize = 12.sp, modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 4.dp))
                Row(Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("" to "参考（D50）", "d65" to "日光", "tungsten" to "钨丝").forEach { (k, l) ->
                        DvChip(l, cfg.printLight == k, { onCfg(cfg.copy(printLight = k)) }, size = 11)
                    }
                }
            }
            "view" -> Column(Modifier.fillMaxWidth()) {
                Text("光学页是冲印之后的观看调整（上游 view 槽），不改底片密度。", color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp))
                ParamBlock("色温", "%+.0f".format(cfg.vTemp), note = "vTemp") {
                    TickerSlider(cfg.vTemp, { onCfg(cfg.copy(vTemp = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("色调", "%+.0f".format(cfg.vTint), note = "vTint") {
                    TickerSlider(cfg.vTint, { onCfg(cfg.copy(vTint = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("曝光", "%+.2f".format(cfg.vExp), note = "vExp") {
                    TickerSlider(cfg.vExp, { onCfg(cfg.copy(vExp = it)) }, {}, -3.0f..3.0f, 0.05f, 0.5f, reduceMotion, 0.0f)
                }
                ParamBlock("对比度", "%+.0f".format(cfg.vCon), note = "vCon") {
                    TickerSlider(cfg.vCon, { onCfg(cfg.copy(vCon = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("亮度", "%+.0f".format(cfg.vBri), note = "vBri") {
                    TickerSlider(cfg.vBri, { onCfg(cfg.copy(vBri = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("饱和度", "%+.0f".format(cfg.vSat), note = "vSat") {
                    TickerSlider(cfg.vSat, { onCfg(cfg.copy(vSat = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("高光", "%+.0f".format(cfg.vHi), note = "vHi") {
                    TickerSlider(cfg.vHi, { onCfg(cfg.copy(vHi = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("阴影", "%+.0f".format(cfg.vSh), note = "vSh") {
                    TickerSlider(cfg.vSh, { onCfg(cfg.copy(vSh = it)) }, {}, -100.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("黑色色阶", "%.0f".format(cfg.vBlk), note = "vBlk") {
                    TickerSlider(cfg.vBlk, { onCfg(cfg.copy(vBlk = it)) }, {}, 0.0f..50.0f, 1.0f, 5.0f, reduceMotion, 0.0f)
                }
                ParamBlock("白色色阶", "%.0f".format(cfg.vWht), note = "vWht") {
                    TickerSlider(cfg.vWht, { onCfg(cfg.copy(vWht = it)) }, {}, 0.0f..50.0f, 1.0f, 5.0f, reduceMotion, 0.0f)
                }
                ParamBlock("暗角", "%.0f".format(cfg.vVig), note = "vVig") {
                    TickerSlider(cfg.vVig, { onCfg(cfg.copy(vVig = it)) }, {}, 0.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("锐化", "%.0f".format(cfg.vSharp), note = "vSharp") {
                    TickerSlider(cfg.vSharp, { onCfg(cfg.copy(vSharp = it)) }, {}, 0.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
                ParamBlock("纹理", "%.0f".format(cfg.vTex), note = "vTex") {
                    TickerSlider(cfg.vTex, { onCfg(cfg.copy(vTex = it)) }, {}, 0.0f..100.0f, 1.0f, 10.0f, reduceMotion, 0.0f)
                }
            }
            "frame" -> Column(Modifier.fillMaxWidth()) {
                Text("边框走 print_frame（胶片边 / 相纸 / 留白等 15 种）；尺度决定颗粒与光晕按多大片幅缩放。", color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp))
                ChoiceRow("片边 · 印刷边框", listOf("none" to "不印边框", "film" to "胶片边 · 底片", "film-positive" to "胶片边 · 正像", "slide-mount" to "幻灯卡纸 2×2", "paper-4x6" to "相纸 4×6", "paper-5x7" to "相纸 5×7", "paper-8x10" to "相纸 8×10", "paper-5x5" to "相纸 5×5", "carrier" to "片夹边 · 暗房", "emulsion" to "乳剂边 · 片门外", "white-mount" to "白色留白", "black-mount" to "黑色留白", "social-square" to "方形画布 1:1", "social-portrait" to "竖版 4:5", "social-story" to "故事 9:16"), cfg.printFrame) { onCfg(cfg.copy(printFrame = it)) }
                ChoiceRow("片框规格（胶片边用）", listOf("135" to "135", "120_6x6" to "120 · 6×6", "120_6x7" to "120 · 6×7", "120_6x9" to "120 · 6×9", "4x5" to "4×5"), cfg.printFrameGate) { onCfg(cfg.copy(printFrameGate = it)) }
                ChoiceRow("片幅尺度", listOf("0" to "不指定", "24.13" to "135 · 24.1 mm", "56" to "120 · 56 mm", "120" to "4×5 · 120 mm"), "%.2f".format(cfg.gaugeMm)) { onCfg(cfg.copy(gaugeMm = it.toFloat())) }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ChoiceRow(title: String, options: List<Pair<String, String>>, current: String, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 6.dp)) {
        Text(title, color = Dv.label2, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        options.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { (k, l) ->
                    Box(Modifier.weight(1f)) { DvChip(l, current == k, { onPick(k) }, size = 11) }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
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
        o.put("digitalRef", cfg.digitalRef); o.put("printFrame", cfg.printFrame); o.put("printFrameGate", cfg.printFrameGate); o.put("gaugeMm", cfg.gaugeMm.toDouble())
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
        o.put("pushStops", cfg.pushStops.toDouble())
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
        o.put("flare", cfg.flare.toDouble())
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
        o.put("filmStrength", cfg.filmStrength.toDouble())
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
        o.put("filmGrain", cfg.filmGrain)
        o.put("condenser", cfg.condenser)
        o.put("printer", cfg.printer)
        o.put("localTone", cfg.localTone)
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
            pushStops = o.optDouble("pushStops", base.pushStops.toDouble()).toFloat(),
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
            flare = o.optDouble("flare", base.flare.toDouble()).toFloat(),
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
            filmStrength = o.optDouble("filmStrength", base.filmStrength.toDouble()).toFloat(),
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
            filmGrain = o.optBoolean("filmGrain", base.filmGrain),
            condenser = o.optBoolean("condenser", base.condenser),
            printer = o.optBoolean("printer", base.printer),
            localTone = o.optBoolean("localTone", base.localTone),
        )
    }.getOrDefault(base)
}
