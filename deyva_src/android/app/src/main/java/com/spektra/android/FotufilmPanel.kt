package com.spektra.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Fotufilm 面板（r171.9.28）。
 *
 * 这一页**刻意和 Deyva 的四页签不同**：Fotufilm 的模型是"胶片档案 + 输出介质"，
 * 颗粒/光晕/邻界效应由 pack 烘焙在物理尺度里，宿主没有对应滑杆可调。硬把它们
 * 映射成 Deyva 的颗粒/光晕滑杆，只会做出两套界面互相说谎的结果。
 *
 * 所以它只有四项：胶片、介质、光源、曝光（外加一个可复现的种子）。
 */

/** 一支可选的胶片档案。 */
data class FotuFilm(val id: String, val label: String, val group: String)

/** 一种输出介质（相纸/拷贝片/数字参考/负片/Log）。 */
data class FotuMedium(val id: String, val label: String, val note: String)

/**
 * Fotufilm 的独立参数状态。
 *
 * **不进** [RecipeSpec] 那 76 项表：那张表绑定的是 MainActivity 里 Deyva 引擎的
 * `by remember` 变量，键名和引擎字段一一对应。同表塞两套引擎的语义会在存配方、
 * 套配方、`buildDelta` 三处同时出错。
 */
data class FotufilmCfg(
    val filmId: String = "portra400",
    val mediumId: String = "crystal_archive",
    /** 场景光源色温，0 = 跟随胶片的 Stock Native。 */
    val kelvin: Float = 0f,
    val exposureEv: Float = 0f,
    /** 颗粒/纹理种子；同一张图同一种子结果可复现。 */
    val seed: Int = 1,
)

/** 内置胶片档案清单。有 `assets/fotufilm/catalog.txt` 时以它为准。 */
object FotufilmCatalog {

    /** 与上游 47 支运行期档案一一对应（ids 取自 FILM-PROFILES.txt）。 */
    val films: List<FotuFilm> = listOf(
        FotuFilm("acros100", "Acros 100", "bw"),
        FotuFilm("aerochrome1443", "Aerochrome 1443", "slide"),
        FotuFilm("aerocolor2460", "Aerocolor 2460", "color"),
        FotuFilm("agfachrome100", "Agfachrome 100", "slide"),
        FotuFilm("agfachrome200", "Agfachrome 200", "slide"),
        FotuFilm("agfachrome50", "Agfachrome 50", "slide"),
        FotuFilm("astia100f", "Astia 100F", "slide"),
        FotuFilm("c200", "C200", "color"),
        FotuFilm("cinestill400d", "CineStill 400D", "cine"),
        FotuFilm("cinestill800t", "CineStill 800T", "cine"),
        FotuFilm("delta3200", "Delta 3200", "bw"),
        FotuFilm("doublex5222", "Double-X 5222", "bw"),
        FotuFilm("ektachromee100", "Ektachrome E100", "slide"),
        FotuFilm("ektar100", "Ektar 100", "color"),
        FotuFilm("eterna500", "ETERNA 500", "cine"),
        FotuFilm("eternavivid500", "ETERNA Vivid 500", "cine"),
        FotuFilm("f64d", "F64D", "slide"),
        FotuFilm("fp4plus125", "FP4 Plus 125", "bw"),
        FotuFilm("gold200", "Gold 200", "color"),
        FotuFilm("hp5plus400", "HP5 Plus 400", "bw"),
        FotuFilm("infraredcolor", "Infrared Color", "slide"),
        FotuFilm("instaxmini", "Instax Mini", "instax"),
        FotuFilm("instaxwide", "Instax Wide", "instax"),
        FotuFilm("kodachrome200", "Kodachrome 200", "slide"),
        FotuFilm("kodachrome25", "Kodachrome 25", "slide"),
        FotuFilm("kodachrome64", "Kodachrome 64", "slide"),
        FotuFilm("kodacolor100", "Kodacolor 100", "color"),
        FotuFilm("lomochromemetropolis", "LomoChrome Metropolis", "color"),
        FotuFilm("lomochromepurple", "LomoChrome Purple", "color"),
        FotuFilm("lomochrometurquoise", "LomoChrome Turquoise", "color"),
        FotuFilm("lomocolor100", "LomoColor 100", "color"),
        FotuFilm("phoenix200", "Phoenix 200", "color"),
        FotuFilm("portra400", "Portra 400", "color"),
        FotuFilm("pro160ns", "Pro 160NS", "color"),
        FotuFilm("pro400h", "Pro 400H", "color"),
        FotuFilm("provia100f", "Provia 100F", "slide"),
        FotuFilm("reala100", "Reala 100", "color"),
        FotuFilm("reala500d", "Reala 500D", "color"),
        FotuFilm("superia200", "Superia 200", "color"),
        FotuFilm("superia400", "Superia 400", "color"),
        FotuFilm("tmax100", "T-Max 100", "bw"),
        FotuFilm("trix400", "Tri-X 400", "bw"),
        FotuFilm("ultramax400", "UltraMax 400", "color"),
        FotuFilm("velvia50", "Velvia 50", "slide"),
        FotuFilm("verita200d", "Verita 200D", "color"),
        FotuFilm("vision250d", "Vision3 250D", "cine"),
        FotuFilm("vision500t", "Vision3 500T", "cine"),
    )

    val media: List<FotuMedium> = listOf(
        FotuMedium("crystal_archive", "Crystal Archive", "相纸 · 彩色"),
        FotuMedium("supra_endura", "Supra Endura", "相纸 · 彩色"),
        FotuMedium("ultra_endura", "Ultra Endura", "相纸 · 彩色"),
        FotuMedium("portra_endura", "Portra Endura", "相纸 · 彩色"),
        FotuMedium("ektacolor", "Ektacolor Edge", "相纸 · 彩色"),
        FotuMedium("fuji_ca", "Fuji CA", "相纸 · 彩色"),
        FotuMedium("ilfochrome", "Ilfochrome", "相纸 · 正片"),
        FotuMedium("cibachrome", "Cibachrome", "相纸 · 正片"),
        FotuMedium("2383", "2383", "拷贝片"),
        FotuMedium("2393", "2393", "拷贝片"),
        FotuMedium("eterna_cp", "ETERNA-CP", "拷贝片"),
        FotuMedium("5386", "5386", "拷贝片"),
        FotuMedium("cp30", "CP30", "拷贝片"),
        FotuMedium("3521xd", "3521XD", "拷贝片"),
        FotuMedium("digital", "数字参考", "无介质"),
        FotuMedium("negative", "负片本身", "调色用"),
        FotuMedium("cineon_log", "Cineon Log", "调色用"),
    )

    private val groups = listOf(
        "color" to "彩色负片", "cine" to "电影卷", "slide" to "反转片",
        "instax" to "一次成像", "bw" to "黑白",
    )

    fun film(id: String): FotuFilm = films.firstOrNull { it.id == id } ?: films.first()
    fun medium(id: String): FotuMedium = media.firstOrNull { it.id == id } ?: media.first()

    /** 按成色工艺分组，界面上一段一段地列，不是四十多颗胶囊横着铺。 */
    fun byGroup(): List<Pair<String, List<FotuFilm>>> =
        groups.map { (g, name) -> name to films.filter { it.group == g } }
}

/**
 * Fotufilm 的参数面板。
 *
 * 与 Deyva 面板共用同一套外观语汇（页签、胶囊、等宽读数、发丝线），但**内容完全
 * 独立**：这里没有片边、没有日期后背、没有暗房滤片 —— 那三样是 Deyva 引擎在
 * 乳剂层上的东西，Fotufilm 的片边是画出来的。
 */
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
    val film = FotufilmCatalog.film(cfg.filmId)
    val medium = FotufilmCatalog.medium(cfg.mediumId)
    // 只列**这台机器上真有档案**的胶片：点一支没有 .fswp 的卷只会得到一句报错，
    // 那不是"可选"，是骗人。装了几支就列几支，剩下的支数如实写在下面。
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // 铺设 15 MB 档案是 IO，必须在 IO 线程做。放在 remember 里会在主线程跑，
    // 首次切到 FotoFilm 会卡住界面（严重点就是 ANR）。
    var installed by remember(available) { mutableStateOf(emptySet<String>()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(available, refreshTick) {
        installed = withContext(Dispatchers.IO) {
            // 顺序不能反：先铺（assets → filesDir），再列。只列不铺永远是空的。
            val n = FotufilmEngine.provision(ctx)
            if (n == 0) Diagnostics.log("fotu", "档案铺设失败：assets 里没有 .fswp 或拷贝全部失败")
            FotufilmEngine.packs(ctx).map { it.name.substringBefore("__") }.toSet()
        }
    }

    Column(
        modifier.fillMaxWidth().fillMaxHeight()
            .verticalScroll(scrollState)
            .padding(vertical = 2.dp)
    ) {
        // 顶行：当前胶片 / 当前介质 —— 和 Deyva 面板的片名行同一位置，
        // 但内容换成"这支档案 + 这张纸"，因为这两样才是 Fotufilm 的主参数。
        Row(
            Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = Dv.Space.gutter,
                top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(film.label, color = Dv.label1, fontSize = Dv.Type.title.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(medium.label, color = Dv.label3, fontSize = 11.sp)
            }
            Text(if (available) "FotoFilm" else "未安装",
                color = if (available) Dv.green else Dv.red, fontSize = 11.sp,
                letterSpacing = 0.4.sp)
        }
        Hairline(alpha = 0.06f)

        Row(Modifier.fillMaxWidth().padding(start = Dv.Space.gutter, end = 8.dp, top = 2.dp, bottom = 8.dp)) {
            UnderlineTabs(
                labels = listOf("胶片", "介质", "光源", "细节"), index = tab,
                onSelect = { tab = it }, reduceMotion = reduceMotion, numbered = true,
            )
        }

        if (!available) {
            Text(
                unavailableReason ?: "FotoFilm 引擎未安装：缺少 libfotufilm_android.so 或胶片档案（.fswp）。" +
                    "面板参数可以保存，但不会出图。",
                color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 8.dp),
            )
        }

        when (tab) {
            0 -> Column(Modifier.fillMaxWidth()) {
                if (installed.isEmpty()) {
                    Text("正在准备胶片档案…", color = Dv.label3, fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 8.dp))
                }
                FotufilmCatalog.byGroup().forEach { (name, all) ->
                    val list = all.filter { it.id in installed }
                    if (list.isEmpty()) return@forEach
                    SheetGroup(name)
                    list.chunked(3).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = Dv.Space.gutter, vertical = 3.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            row.forEach { f ->
                                DvChip(f.label, cfg.filmId == f.id,
                                    { onCfg(cfg.copy(filmId = f.id)) }, size = 11)
                            }
                        }
                    }
                }
                val missing = FotufilmCatalog.films.size - installed.size
                if (missing > 0) {
                    Text(
                        "还有 $missing 支胶片的档案没装。补齐后会直接出现，不用重装应用。",
                        color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                        modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp),
                    )
                    Box(
                        Modifier.padding(horizontal = Dv.Space.gutter, vertical = 2.dp)
                            .clip(RoundedCornerShape(Dv.rTile))
                            .background(Dv.accent.copy(alpha = 0.16f))
                            .iosTap(pressDim = 0.7f) { refreshTick++ }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text("重新扫描档案", color = Dv.accent, fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            1 -> Column(Modifier.fillMaxWidth()) {
                SheetGroup("输出介质")
                // 介质是胶片档案自带的一部分（同一支卷 + 同一张纸才是一张完整的照片），
                // 所以这里只有当前这支档案的介质，没有可切换的列表。
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(film.label, color = Dv.label1, fontSize = Dv.Type.body.sp)
                        Text("随档案自带：${medium.note}", color = Dv.label3, fontSize = 11.sp)
                    }
                    Text("已锁定", color = Dv.label3, fontSize = 11.sp, letterSpacing = 0.4.sp)
                }
                Hairline(alpha = 0.06f)
                Text(
                    "胶片和相纸在 Fotufilm 里是一体的：一支卷配一张纸才算一次完整的冲洗，" +
                        "所以介质跟着档案走，不单独换。",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 8.dp),
                )
            }
            2 -> Column(Modifier.fillMaxWidth()) {
                ParamBlock(
                    "曝光", "%+.2f 档".format(cfg.exposureEv), note = "exposure",
                ) {
                    TickerSlider(
                        value = cfg.exposureEv, onValueChange = { onCfg(cfg.copy(exposureEv = it)) },
                        onValueChangeFinished = {}, valueRange = -2f..2f, snapStep = 0.05f,
                        majorStep = 0.5f, reduceMotion = reduceMotion, default = 0f,
                    )
                }
                ParamBlock(
                    "场景光源",
                    if (cfg.kelvin <= 0f) "Stock Native" else "%.0f K".format(cfg.kelvin),
                    note = "scene kelvin",
                ) {
                    TickerSlider(
                        value = cfg.kelvin, onValueChange = { onCfg(cfg.copy(kelvin = it)) },
                        onValueChangeFinished = {}, valueRange = 0f..9000f, snapStep = 50f,
                        majorStep = 500f, reduceMotion = reduceMotion, default = 0f,
                    )
                }
                Text(
                    "0 = 跟随胶片档案自己的场景光；非零表示按这个色温重新照明后再曝光。",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 6.dp),
                )
            }
            else -> Column(Modifier.fillMaxWidth()) {
                ParamBlock("颗粒种子", "%d".format(cfg.seed), note = "seed") {
                    TickerSlider(
                        value = cfg.seed.toFloat(),
                        onValueChange = { onCfg(cfg.copy(seed = it.toInt().coerceAtLeast(1))) },
                        onValueChangeFinished = {}, valueRange = 1f..99f, snapStep = 1f,
                        majorStep = 10f, reduceMotion = reduceMotion, default = 1f,
                    )
                }
                Hairline(alpha = 0.06f)
                Text(
                    "颗粒大小、光晕、邻界效应按这支胶片的实测参数烘焙在档案里，" +
                        "没有单独滑杆 —— 它们本来就是同一支胶片的物理属性，不是风格滤镜。",
                    color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 8.dp),
                )
                Hairline(alpha = 0.06f)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column {
                        Text("档案：${film.label}", color = Dv.label2, fontSize = 12.sp)
                        Text("介质：${medium.label} · ${medium.note}", color = Dv.label3, fontSize = 11.sp)
                        Text(
                            if (available) "引擎就绪" else "引擎未安装",
                            color = if (available) Dv.green else Dv.red, fontSize = 11.sp,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/**
 * FotoFilm 的配方快照（r171.9.28）。
 *
 * 和 Deyva 的 76 项表**完全分开**：那边是 MainActivity 里几十个 `by remember`
 * 变量的取/设闭包，键名与引擎字段一一对应；这边只有五个字段。共用一套 JSON
 * 只会让"套了一看没变"这种 bug 再出现一次。
 */
object FotufilmRecipe {
    fun snapshot(cfg: FotufilmCfg): String = org.json.JSONObject()
        .put("filmId", cfg.filmId)
        .put("mediumId", cfg.mediumId)
        .put("kelvin", cfg.kelvin.toDouble())
        .put("exposureEv", cfg.exposureEv.toDouble())
        .put("seed", cfg.seed)
        .toString()

    /** 缺键一律沿用 [base]：老配方少字段时不该把用户此刻的调整抹掉。 */
    fun apply(json: String, base: FotufilmCfg): FotufilmCfg = runCatching {
        val o = org.json.JSONObject(json)
        base.copy(
            filmId = o.optString("filmId", base.filmId),
            mediumId = o.optString("mediumId", base.mediumId),
            kelvin = o.optDouble("kelvin", base.kelvin.toDouble()).toFloat(),
            exposureEv = o.optDouble("exposureEv", base.exposureEv.toDouble()).toFloat(),
            seed = o.optInt("seed", base.seed),
        )
    }.getOrDefault(base)
}
