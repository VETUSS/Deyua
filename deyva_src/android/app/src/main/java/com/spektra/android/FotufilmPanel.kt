package com.spektra.android

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spektralab.engine.FotuFilm

/**
 * FotoFilm 面板（r171.9.32）。
 *
 * 接的是上游完整宿主，所以这一版有三处和之前不同：
 *  - 47 支胶片全部可用（清单来自它的 `catalog.txt`，不是仓库里手写的表）
 *  - **介质真的能选**：每支卷有自己的可用性表（彩色纸九种 / 正片两种 Ilfochrome /
 *    一次成像只有屏幕），点了会重冲
 *  - 参数用宿主真实存在的输入：曝光、暖度、色调、推冲、过期年数、漂白
 */

/** 字段与 [FotuFilm.process] 的入参一一对应 —— 不是界面上凭空造的滑杆。 */
data class FotufilmCfg(
    val filmId: String = "portra400",
    val mediumId: String = "crystal-archive",
    val exposureEv: Float = 0f,
    /** 暖度：正 = 偏黄，负 = 偏青。 */
    val warmth: Float = 0f,
    /** 色调：正 = 偏洋红，负 = 偏绿。 */
    val tint: Float = 0f,
    /** 过期年数：胶片老化，感光与对比一起变。 */
    val expiredYears: Float = 0f,
    /** 漂白：0 = 正常，1 = 跳漂留银。 */
    val bleach: Float = 0f,
    /** 推冲档数。 */
    val pushStops: Float = 0f,
)

/** 胶片清单门面：数据来自 `assets/fotufilm/catalog.txt`（47 行随包走）。 */
object FotufilmCatalog {

    private var stocks: List<FotuFilm.Stock> = emptyList()
    private var ready = false

    fun init(ctx: Context) {
        if (ready) return
        stocks = runCatching { FotuFilm.readCatalog(ctx) }.getOrDefault(emptyList())
        ready = true
    }

    fun films(): List<FotuFilm.Stock> = stocks

    fun film(id: String): FotuFilm.Stock? =
        stocks.firstOrNull { it.id == id }
            ?: stocks.firstOrNull { it.id == "portra400" }
            ?: stocks.firstOrNull()

    /** 按成色工艺分组：彩色负片 / 反转片 / 一次成像 / 黑白。 */
    fun groups(): List<Pair<String, List<FotuFilm.Stock>>> {
        val byKind = stocks.groupBy {
            when {
                it.reflection -> "一次成像"
                it.reversal -> "反转片"
                it.monochrome -> "黑白"
                else -> "彩色负片"
            }
        }
        return listOf("彩色负片", "反转片", "一次成像", "黑白").mapNotNull { k ->
            byKind[k]?.let { k to it }
        }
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
    var tab by remember { mutableIntStateOf(0) }
    val stock = FotufilmCatalog.film(cfg.filmId)
    val mediums = remember(cfg.filmId) { FotufilmEngine.mediaFor(cfg.filmId) }

    Column(
        modifier.fillMaxWidth().fillMaxHeight()
            .verticalScroll(scrollState)
            .padding(vertical = 2.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter,
                top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stock?.name ?: "未安装", color = Dv.label1, fontSize = Dv.Type.title.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    FotufilmEngine.mediumLabel(cfg.mediumId) +
                        (stock?.kindMark()?.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""),
                    color = Dv.label3, fontSize = 11.sp,
                )
            }
            Text(if (available) "FotoFilm" else "未安装",
                color = if (available) Dv.green else Dv.red, fontSize = 11.sp, letterSpacing = 0.4.sp)
        }
        Hairline(alpha = 0.06f)

        Row(Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = 8.dp, top = 2.dp, bottom = 8.dp)) {
            UnderlineTabs(
                labels = listOf("胶片", "介质", "影调", "冲洗"), index = tab,
                onSelect = { tab = it }, reduceMotion = reduceMotion, numbered = true,
            )
        }

        if (!available) {
            Text(
                unavailableReason ?: "FotoFilm 引擎未安装。",
                color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 8.dp),
            )
        }

        when (tab) {
            0 -> Column(Modifier.fillMaxWidth()) {
                FotufilmCatalog.groups().forEach { (name, list) ->
                    SheetGroup(name)
                    list.chunked(3).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = Dv.Space.gutter, vertical = 3.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            row.forEach { f ->
                                DvChip(f.name, cfg.filmId == f.id, {
                                    // 换卷时连介质一起带回这支卷的默认介质 ——
                                    // 正片放不进彩色纸的骨架，留着会让冲洗直接失败。
                                    onCfg(cfg.copy(
                                        filmId = f.id,
                                        mediumId = FotufilmEngine.defaultMedium(f.id),
                                    ))
                                }, size = 11)
                            }
                        }
                    }
                }
            }
            1 -> Column(Modifier.fillMaxWidth()) {
                SheetGroup("输出介质")
                mediums.chunked(2).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = Dv.Space.gutter, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        row.forEach { m ->
                            DvChip(
                                FotufilmEngine.mediumLabel(m), cfg.mediumId == m,
                                { onCfg(cfg.copy(mediumId = m)) }, size = 11,
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                Text(
                    "介质决定印相/扫描那一步：相纸是投影印相，Ilfochrome 是正片直印，" +
                        "「数字参考」不印纸。换卷时会回到这支卷的默认介质。",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 8.dp),
                )
            }
            2 -> Column(Modifier.fillMaxWidth()) {
                ParamBlock("曝光", "%+.2f 档".format(cfg.exposureEv), note = "ev") {
                    TickerSlider(cfg.exposureEv, { onCfg(cfg.copy(exposureEv = it)) }, {},
                        -2f..2f, 0.05f, 0.5f, reduceMotion, 0f)
                }
                ParamBlock("暖度", "%+.2f".format(cfg.warmth), note = "warmth") {
                    TickerSlider(cfg.warmth, { onCfg(cfg.copy(warmth = it)) }, {},
                        -1f..1f, 0.02f, 0.25f, reduceMotion, 0f)
                }
                ParamBlock("色调", "%+.2f".format(cfg.tint), note = "tint") {
                    TickerSlider(cfg.tint, { onCfg(cfg.copy(tint = it)) }, {},
                        -1f..1f, 0.02f, 0.25f, reduceMotion, 0f)
                }
            }
            else -> Column(Modifier.fillMaxWidth()) {
                ParamBlock("推冲", "%+.1f 档".format(cfg.pushStops), note = "push") {
                    TickerSlider(cfg.pushStops, { onCfg(cfg.copy(pushStops = it)) }, {},
                        0f..2f, 0.1f, 0.5f, reduceMotion, 0f)
                }
                ParamBlock("过期", "%.0f 年".format(cfg.expiredYears), note = "expired") {
                    TickerSlider(cfg.expiredYears, { onCfg(cfg.copy(expiredYears = it)) }, {},
                        0f..30f, 1f, 5f, reduceMotion, 0f)
                }
                ParamBlock("漂白", "%.2f".format(cfg.bleach), note = "bleach") {
                    TickerSlider(cfg.bleach, { onCfg(cfg.copy(bleach = it)) }, {},
                        0f..1f, 0.02f, 0.25f, reduceMotion, 0f)
                }
                Hairline(alpha = 0.06f)
                Text(
                    "颗粒、光晕、邻界效应随这支卷的实测光谱数据走，没有单独滑杆 —— " +
                        "它们是同一支胶片的物理属性，不是风格滤镜。",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 8.dp),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** FotoFilm 配方快照：与 Deyva 的 76 项表完全分开，只有这八个字段。 */
object FotufilmRecipe {
    fun snapshot(cfg: FotufilmCfg): String = org.json.JSONObject()
        .put("filmId", cfg.filmId)
        .put("mediumId", cfg.mediumId)
        .put("exposureEv", cfg.exposureEv.toDouble())
        .put("warmth", cfg.warmth.toDouble())
        .put("tint", cfg.tint.toDouble())
        .put("expiredYears", cfg.expiredYears.toDouble())
        .put("bleach", cfg.bleach.toDouble())
        .put("pushStops", cfg.pushStops.toDouble())
        .toString()

    fun apply(json: String, base: FotufilmCfg): FotufilmCfg = runCatching {
        val o = org.json.JSONObject(json)
        base.copy(
            filmId = o.optString("filmId", base.filmId),
            mediumId = o.optString("mediumId", base.mediumId),
            exposureEv = o.optDouble("exposureEv", base.exposureEv.toDouble()).toFloat(),
            warmth = o.optDouble("warmth", base.warmth.toDouble()).toFloat(),
            tint = o.optDouble("tint", base.tint.toDouble()).toFloat(),
            expiredYears = o.optDouble("expiredYears", base.expiredYears.toDouble()).toFloat(),
            bleach = o.optDouble("bleach", base.bleach.toDouble()).toFloat(),
            pushStops = o.optDouble("pushStops", base.pushStops.toDouble()).toFloat(),
        )
    }.getOrDefault(base)
}
