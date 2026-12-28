package com.spektra.android

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 第 3 轮「胶片」页外壳。
 *
 * 不重写任何筛选 / 选片 / 出片方式逻辑：原 `FilmPaperTab` 的两级筛选（厂商 → 系列）、
 * `校色 / 原色`、分组标题、子段（胶片 / 相纸）全部按原样承载；只把主角网格换成
 * [FilmShelfCard] 的胶片盒封面规格，并撤掉底部曝光滑杆（曝光搬到「调色」页）。
 */
@Composable
fun FilmShelf(
    thumbCache: Map<String, Bitmap>,
    section: Int, onSection: (Int) -> Unit,
    filmVariant: String, onFilmVariant: (String) -> Unit,
    printVariant: String, onPrintVariant: (String) -> Unit,
    bwGrade: String = BW_GRADE_DEFAULT, onBwGrade: (String) -> Unit = {},
    scanFilm: Boolean, onScanFilm: (Boolean) -> Unit,
    diActive: Boolean, onDi: (Boolean) -> Unit,
    autoScanPositive: Boolean = false, onAutoScanPositive: (Boolean) -> Unit = {},
    isPositiveFilm: Boolean = false,
    filmTrueColor: Boolean, onFilmTrueColor: (Boolean) -> Unit,
    onVisible: (List<String>) -> Unit = {},
    reduceMotion: Boolean,
    usePackageArt: Boolean = false,
    modifier: Modifier = Modifier,
) {
    FilmPaperTab(
        thumbCache = thumbCache,
        section = section, onSection = onSection,
        filmVariant = filmVariant, onFilmVariant = onFilmVariant,
        printVariant = printVariant, onPrintVariant = onPrintVariant,
        bwGrade = bwGrade, onBwGrade = onBwGrade,
        scanFilm = scanFilm, onScanFilm = onScanFilm,
        diActive = diActive, onDi = onDi,
        autoScanPositive = autoScanPositive, onAutoScanPositive = onAutoScanPositive,
        isPositiveFilm = isPositiveFilm,
        exposureEv = 0f, onEvChange = {}, onEvCommit = {},
        filmTrueColor = filmTrueColor, onFilmTrueColor = onFilmTrueColor,
        onVisible = onVisible, reduceMotion = reduceMotion,
        showSubtabs = false, usePackageArt = usePackageArt,
        shelfStyle = true,
        modifier = modifier,
    )
}

/** ISO：从型号 id 里读常见感光度；相纸与无感光度型号显示「—」。 */
private fun filmIso(id: String, label: String): String {
    val m = Regex("(?i)(?:^|[^0-9])(2[56]|50|64|100|125|160|200|320|400|800|1600|3200|6400)(?:[^0-9]|$)")
        .find(id) ?: Regex("(?i)(?:^|[^0-9])(100|200|400|800|1600|3200)(?:[^0-9]|$)").find(label)
    return m?.groupValues?.get(1)?.let { "$it ISO" } ?: "—"
}

/** 单行片名按可用宽度自动缩字号（不换行、不省略），供夜/日胶片卡共用。 */
@Composable
private fun fitSingleLineSp(text: String, maxW: Dp, maxSp: Float, minSp: Float): TextUnit {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val maxPx = with(density) { maxW.toPx() }
    val measured = measurer.measure(
        AnnotatedString(text),
        style = TextStyle(fontFamily = Dv.serif, fontWeight = FontWeight.Normal, fontSize = maxSp.sp),
        maxLines = 1,
    ).size.width
    return (maxSp * (maxPx / measured.coerceAtLeast(1).toFloat())).coerceIn(minSp, maxSp).sp
}

/**
 * 胶片盒卡片：112dp 宽；成品盒图由 `FilmBoxMap.box()` 原样直出，禁止叠字。
 * 夜：108×106dp 托槽内盒图旋转斜放于上方 84dp 安全区，片名独立占底部标牌带。
 * 日：无托槽，盒图正放纸面，片名在盒下。
 * 点选 `iosTap` 自带 `Haptics.tick` 与 pressDown / pressUp scale 0.96。
 */
@Composable
fun FilmShelfCard(
    id: String,
    label: String,
    selected: Boolean,
    reduceMotion: Boolean,
    onClick: () -> Unit,
    slot: Int = 0,
    /** [第 10 轮] 导入照片后按该胶片 / 相纸冲洗出的小缩略图，放进盒面中央标签窗。 */
    thumb: Bitmap? = null,
    modifier: Modifier = Modifier,
) {
    val night = DvTheme.night.value
    val nameDot = label.indexOf(" · ")
    val mainName = if (nameDot > 0) label.substring(0, nameDot) else label
    val iso = filmIso(id, label)
    val sub = if (iso != "—") iso else "135"
    val boxRes = FilmBoxMap.box(id, night)
    val rotation = when (slot % 3) { 0 -> -10f; 1 -> -7f; else -> -11f }
    val titleSp = fitSingleLineSp(mainName, 100.dp, 13f, 11f)

    Column(
        modifier.width(112.dp).padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (night) {
            // 夜景：108×106dp 托槽 + 84dp 成品盒斜放；盒面文字已烘焙，禁止叠字
            Box(
                Modifier.size(width = 108.dp, height = 106.dp)
                    .iosTap(pressScale = 0.96f, pressDim = 0.92f, haptic = true, onClick = onClick),
            ) {
                androidx.compose.foundation.Image(
                    painter = painterResource(R.drawable.skin_film_well_night),
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize(),
                )
                // [第 6 轮 P0-2] 井内上部 84dp 为盒图安全区：按旋转后包围盒居中，
                // 78dp 宽盒旋转 ≤11° 后包围盒高 ≈69dp ≤80dp，底部留足 22dp 标牌带。
                Box(
                    Modifier.fillMaxWidth().height(84.dp)
                        .align(Alignment.TopCenter).offset(y = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    FilmBoxFace(boxRes, thumb, mainName, 78.dp, rotation)
                }
                Text(
                    mainName,
                    color = Dv.label1,
                    fontSize = titleSp,
                    fontFamily = Dv.serif,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp).fillMaxWidth(),
                )
                if (selected) {
                    Box(
                        Modifier.matchParentSize()
                            .border(width = 1.5.dp, color = Dv.accent,
                                shape = RoundedCornerShape(12.dp)),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(sub, color = Dv.label2, fontSize = 11.sp, maxLines = 1)
                if (selected) {
                    Spacer(Modifier.width(6.dp))
                    Text("使用中", color = Dv.accentText, fontSize = 11.sp, maxLines = 1)
                }
            }
        } else {
            // 日景：无托槽，米白插画零售盒（含侧脊与落影）正放纸面，不旋转不投影
            Column(
                Modifier.iosTap(pressScale = 0.96f, pressDim = 0.92f, haptic = true, onClick = onClick),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FilmBoxFace(boxRes, thumb, mainName, 84.dp, 0f)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (selected) {
                        Box(Modifier.size(4.dp).clip(CircleShape).background(Dv.accent))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        mainName,
                        color = if (selected) Dv.accent else Dv.label1,
                        fontSize = titleSp,
                        fontFamily = Dv.serif,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
                Text(sub, color = Dv.label2, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

/**
 * 盒面：成品胶片盒原样直出，导入照片后把该胶片冲洗出的小缩略图放进盒面预留相框。
 * [第 12 轮] 夜/日盒图版式不同，分别按实测窗口定位：
 *  · 夜盒 640×460：中央深色标签窗 x 12.5%–87.5%、y 27.8%–72.2%
 *  · 日盒 730×720：下方风景相框 x 46..595 / 730、y 348..646 / 720，
 *    与盒面自带风景对齐，KODAK / 片名 / 侧脊文字全部保留。
 * 缩略图与盒面同旋转，不破坏新胶片盒图标。
 */
@Composable
private fun FilmBoxFace(
    boxRes: Int,
    thumb: Bitmap?,
    mainName: String,
    width: Dp,
    rotation: Float,
) {
    val night = DvTheme.night.value
    val boxAspect = if (night) 640f / 460f else 730f / 720f
    val winX = if (night) 0.125f else 46f / 730f
    val winY = if (night) 0.278f else 348f / 720f
    val winW = if (night) 0.750f else 549f / 730f
    val winH = if (night) 0.444f else 298f / 720f
    Box(Modifier.width(width).graphicsLayer { rotationZ = rotation }) {
        androidx.compose.foundation.Image(
            painter = painterResource(boxRes),
            contentDescription = mainName,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth(),
        )
        if (thumb != null) {
            BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(boxAspect)) {
                Box(
                    Modifier.offset(x = maxWidth * winX, y = maxHeight * winY)
                        .size(maxWidth * winW, maxHeight * winH)
                        .clip(RoundedCornerShape(2.dp)),
                ) {
                    androidx.compose.foundation.Image(
                        bitmap = thumb.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}
