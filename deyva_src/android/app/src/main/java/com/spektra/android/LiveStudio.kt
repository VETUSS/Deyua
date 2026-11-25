package com.spektra.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 取景器 / 观片台（r50，界面语言 r118 重写）。
 *
 * 一页两级：上面是 live 画面，下面是成片控制条。切换只看一眼就懂 —— 顶部两枚卡片，
 * 画面立刻换（同一个底片、两套时间轴），不用退回列表再进另一页。
 *
 * 出片两条路：[LiveMovie] 的 MP4 与"JPEG + 尾部 MP4"的动态照片。
 *
 * ## r118：这一页为什么整篇重写
 *
 * 全仓的界面语言从 r114 就换成了「浮起的玻璃面 + 五档圆角」，但这一页**一个
 * 圆角都没有**：顶栏是贴边通栏、模式选择是两块直角矩形、按钮是方的、清晰度
 * 选择是一张只有上圆角的贴底表。它和主界面读起来像两个 app —— 用户点进
 * 「取景器」的那一刻，界面会"退回到上一代"。
 *
 * 原因很实在：这一页是 r50 写的，之后每一次界面重构（r111 仪器、r113 工单、
 * r114 光、r115 液态玻璃）都只改了主路径，它不在视野里。这次按同一套令牌
 * 整篇重做，**没有动一行逻辑**：状态、导出、进度、编码器全部原样。
 */
@Composable
fun LiveStudioPage(rec: ExportRecord, initialStyle: Int, onBack: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var style by remember { mutableIntStateOf(initialStyle) }
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var quality by remember { mutableStateOf(LiveMovie.Quality.LIST[0]) }
    var showQuality by remember { mutableStateOf(false) }
    // 实况照片的时长。默认微信 3 秒：朋友圈只认这个长度，超了整张退回静态封面。
    // 「完整 5.6 秒」留给相册、系统分享和不挑时长的平台 —— 内容一模一样，
    // 前者是把同一镜叙事重新编排进 3 秒（见 LiveFx.Warp），不是裁掉一截。
    var length by remember { mutableStateOf(LiveMovie.LiveLength.LIST[0]) }
    // 这次编码出去的是实况还是视频 —— 进度面板上的秒数要跟着它走
    var liveEncoding by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(-1f) }
    val stopFlag = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var note by remember { mutableStateOf<LiveMovie.Result?>(null) }
    /**
     * 预览是否在播（r122）。
     *
     * 上一版进来就无限循环：这一页是"看效果"的地方，可重复播放是它的本职；
     * 但用户想看清某一帧的时候，没有任何办法让它停下 —— 只能退出去再进来，
     * 而进来又立刻开始转。这是**体验层面的 bug**，不是功能缺失。
     *
     * 默认播放，点画面或右下角那枚按钮切换。暂停时停在那颗帧上不动，
     * 再点从原地继续（时间轴不归零，见 [LiveStageView.setPaused]）。
     */
    var playing by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    val seed = remember(rec.id) { rec.id.hashCode() }
    // 这张成片带片边时，门洞只占整张图中间的一块。取景器里看进去的**只有门洞**，
    // 片基（齿孔、边码）留给最后一帧。没开片边 / 不认识的片幅 → null，整张就是画面。
    val gate = remember(rec.id, rec.edge, rec.width, rec.height) {
        LiveFx.gateFracFor(rec.edge, rec.width, rec.height)
    }

    LaunchedEffect(rec.id) {
        bmp = withContext(Dispatchers.IO) {
            ExportStore.viewOf(ctx, rec, 2560)
        }
    }

    // 导出中不让返回：一退页面，软/硬件编码器就会挂在半路，下次进来还要重新初始化的坑
    DvBackHandler {
        if (progress < 0f) {
            if (showQuality) showQuality = false else onBack()
        }
    }

    fun startLive(livePhoto: Boolean) {
        val src = bmp ?: return
        if (progress >= 0f) return
        progress = 0f
        stopFlag.set(false)
        note = null
        liveEncoding = livePhoto
        scope.launch {
            // 只有实况照片走重映射；独立视频始终是完整 5.6 秒那一镜。
            val warp = if (livePhoto && length.wechat) LiveFx.wechatWarp(style) else null
            val r = withContext(Dispatchers.Default) {
                LiveMovie.export(
                    ctx = ctx, photo = src, style = style, seed = seed,
                    quality = quality, seconds = LiveFx.LOOP, livePhoto = livePhoto,
                    warp = warp,
                    gate = gate,
                    metaLine = "胶片: ${rec.filmLabel} · ${rec.mode}: ${rec.printLabel}",
                    onProgress = { p ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post { progress = p }
                    },
                    shouldStop = { stopFlag.get() },
                )
            }
            progress = -1f
            note = r
            if (r.ok) Haptics.detent(ctx)
        }
    }

    Box(Modifier.fillMaxSize().background(Dv.stage)) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            // ---------- 顶栏：和主界面同一个浮起玻璃胶囊 ----------
            DvScreenBar(
                title = if (style == LiveFx.VIEWFINDER) "取景器" else "观片台",
                meta = rec.filmLabel,
                onBack = { if (progress < 0f) onBack() },
                trailing = {
                    Row(
                        Modifier.clip(RoundedCornerShape(Dv.rChip))
                            .background(Dv.accentDim)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(5.dp).clip(RoundedCornerShape(Dv.rChip)).background(Dv.accent))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "LIVE · ${if (length.wechat) "3" else "5.6"}s",
                            color = Dv.accent, fontSize = Dv.Type.micro.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
            )

            // ---------- 效果切换：两枚圆角卡片 ----------
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter + 2.dp)
                    .padding(top = 10.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ModeChip("取景器", "腰平 · 快门 · 出片", style == LiveFx.VIEWFINDER, Modifier.weight(1f)) {
                    style = LiveFx.VIEWFINDER; tick++
                }
                ModeChip("观片台", "灯亮 · 过曝 · 落定", style == LiveFx.PRINT, Modifier.weight(1f)) {
                    style = LiveFx.PRINT; tick++
                }
            }

            // ---------- 画面 ----------
            Box(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = Dv.Space.gutter + 2.dp)
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                val b = bmp
                val ratio = if (rec.height > 0) rec.width.toFloat() / rec.height else 0.8f
                Box(
                    // 只给比例、不 fillMaxSize：fillMaxSize 会把宽高都钉死，
                    // aspectRatio 就失效了，画面会被拉成容器比例，与导出的画幅对不上。
                    Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = true)
                        .shadow(elevation = 24.dp, shape = RoundedCornerShape(Dv.rCard), clip = false,
                            ambientColor = Color.Black, spotColor = Color.Black)
                        .clip(RoundedCornerShape(Dv.rCard))
                        .background(Color.Black)
                        .border(1.dp, Dv.Edge.idle, RoundedCornerShape(Dv.rCard))
                        // [r122] 画面本身就是播放/暂停开关。点一下停住，再点继续 ——
                        // 这是所有播放器共同的肌肉记忆，不需要教。
                        .iosTap(pressDim = 1f) { if (progress < 0f) playing = !playing }
                ) {
                    if (b != null) {
                        AndroidView(
                            factory = { c -> LiveStageView(c) },
                            update = { v ->
                                v.seed = seed
                                v.style = style
                                v.gate = gate
                                // 编码时冻住预览：软件画布那一路要吃满一个核，GPU 那一路
                                // 还在 60 fps 重绘同一张画面，纯粹是抢资源。
                                // [r122] 用户主动暂停也算冻结，但要保留时间轴位置 ——
                                // 编码那种冻结是从头开始准备的，两件事不能共用一个语义。
                                v.setPaused(!playing || progress >= 0f)
                                v.setPhoto(b, tick)
                            },
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(Dv.rCard)),
                        )
                    } else {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Dv.accent, strokeWidth = 2.dp)
                        }
                    }
                    // 角标：告诉用户"这是会动的"。胶囊，不是直角块。
                    Row(
                        Modifier.align(Alignment.TopStart).padding(10.dp)
                            .clip(RoundedCornerShape(Dv.rChip))
                            .background(Color.Black.copy(alpha = 0.46f))
                            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(Dv.rChip))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(4.dp).clip(RoundedCornerShape(Dv.rChip)).background(Dv.accent))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "LIVE", color = Dv.label1, fontSize = 10f.sp,
                            fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
                        )
                    }
                    // 播放 / 暂停（r122）：浮在画面右下角的一枚玻璃圆钮。
                    //
                    // 它是这一页唯一的新控件，所以做得比"播放条"更轻：白玻璃珠 +
                    // 深色线性图标；暂停时图标换成三角，并压一圈琥珀 ——
                    // 播 / 停各有一眼可辨的样子。
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(10.dp).size(38.dp)
                            // [r135] 半透明玻璃不能用平台阴影（会从内部透出内框），
                            // 统一走 ringShadow。
                            .ringShadow(Dv.rChip, 8.dp)
                            .glass(
                                radius = Dv.rChip,
                                fill = Color.White.copy(alpha = if (playing) 0.55f else 0.82f),
                                rimTop = 0.85f,
                                rimBottom = 0.12f,
                                topHaze = 0.40f,
                            )
                            .then(
                                if (playing) Modifier
                                else Modifier.border(1.dp, Dv.accent.copy(alpha = 0.55f),
                                    RoundedCornerShape(Dv.rChip))
                            )
                            .semantics { contentDescription = if (playing) "暂停" else "播放" }
                            .iosTap(enabled = progress < 0f, pressScale = 0.92f, pressDim = 0.9f,
                                haptic = true) { playing = !playing },
                        contentAlignment = Alignment.Center,
                    ) {
                        GlyphIcon(
                            if (playing) Glyph.Pause else Glyph.Play,
                            if (playing) Dv.label1 else Dv.accent, 15.dp,
                        )
                    }
                }
            }

            // ---------- 结果 / 说明 ----------
            Box(
                Modifier.fillMaxWidth().heightIn(min = 32.dp)
                    .padding(horizontal = Dv.Space.gutter + 4.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                val n = note
                when {
                    progress >= 0f -> Text(
                        "正在逐帧渲染并编码… 画面与预览完全一致",
                        color = Dv.label3, fontSize = Dv.Type.micro.sp, textAlign = TextAlign.Center,
                    )
                    n != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            n.message, color = if (n.ok) Dv.label1 else Dv.red,
                            fontSize = Dv.Type.label.sp, textAlign = TextAlign.Center,
                        )
                        if (n.detail.isNotBlank()) Text(
                            n.detail, color = Dv.label3, fontSize = Dv.Type.micro.sp,
                            textAlign = TextAlign.Center, lineHeight = 14.sp,
                        )
                    }
                    else -> Text(
                        if (style == LiveFx.VIEWFINDER)
                            "哈苏 503 的腰平取景：低头看进去是一块 6×6 的方形对焦屏，左右是反的 —— " +
                                "屏上只有画面本身，片基和齿孔不在对焦屏上。" +
                                "对焦拉实、反光镜拍上去、屏黑一拍再亮起来 —— 那一下有真的快门声。" +
                                "最后定格，再切到这张成片：带不带片边，和导出的那张完全一样。"
                        else "按当前成片模拟观片：先听见开关的「咔」，灯才亮；亮的瞬间先过曝，" +
                            "再像眼睛适应那样落回常曝光，之后灯管的嗡鸣一直垫在底下。",
                        color = Dv.label3, fontSize = Dv.Type.micro.sp,
                        textAlign = TextAlign.Center, lineHeight = 14.sp,
                    )
                }
            }

            // ---------- 清晰度 ----------
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter + 2.dp)
                    .height(46.dp)
                    .cardSurface(radius = Dv.rBtn)
                    .iosTap(pressDim = 0.7f) { showQuality = true }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlyphIcon(Glyph.Video, Dv.label3, 15.dp)
                Spacer(Modifier.width(9.dp))
                Text("清晰度", color = Dv.label2, fontSize = Dv.Type.body.sp)
                Spacer(Modifier.width(8.dp))
                Text(quality.label, color = Dv.label1, fontSize = Dv.Type.body.sp,
                    fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Text("长边上限 1440", color = Dv.label3, fontSize = Dv.Type.micro.sp)
                Spacer(Modifier.width(6.dp))
                GlyphIcon(Glyph.Chevron, Dv.label3, 12.dp, rotation = 90f)
            }

            // ---------- 实况时长 ----------
            // 只对实况照片生效。做成一排两档而不是一个开关：用户得看见"3 秒"和
            // "完整 5.6 秒"是**同一镜**的两种长度，否则很容易以为短的那版被剪掉了。
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter + 2.dp)
                    .padding(top = 8.dp).height(46.dp)
                    .cardSurface(radius = Dv.rBtn)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("实况时长", color = Dv.label2, fontSize = Dv.Type.body.sp)
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.clip(RoundedCornerShape(Dv.rChip))
                        .background(Dv.Surface.sunken).padding(2.dp),
                ) {
                    LiveMovie.LiveLength.LIST.forEach { l ->
                        val on = l == length
                        Box(
                            Modifier.height(30.dp).clip(RoundedCornerShape(Dv.rChip))
                                .background(if (on) Dv.accent else Color.Transparent)
                                .iosTap(pressDim = 0.6f) { length = l; note = null }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                l.label,
                                color = if (on) Dv.accentInk else Dv.label3,
                                fontSize = Dv.Type.micro.sp,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }

            // ---------- 三个动作 ----------
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter + 2.dp)
                    .padding(top = 10.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RoundAction(Modifier.weight(1f), Glyph.Play, "重播", enabled = progress < 0f) {
                    // 重播 = 时间轴归零 + 继续播（暂停中按它，就是"从头再放一遍"）
                    note = null; playing = true; tick++
                }
                RoundAction(
                    Modifier.weight(1f), Glyph.Video, "视频",
                    enabled = progress < 0f && bmp != null,
                ) { startLive(false) }
                PrimaryAction(
                    Modifier.weight(1.5f), Glyph.Live, "Live Photo",
                    enabled = progress < 0f && bmp != null,
                ) { startLive(true) }
            }
        }

        // ---------- 编码中 ----------
        if (progress >= 0f) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f))
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier.shadow(elevation = 30.dp, shape = RoundedCornerShape(Dv.rCard), clip = false,
                            ambientColor = Color.Black, spotColor = Color.Black)
                        .cardSurface(radius = Dv.rCard, fill = Dv.panelRaised, rimTop = 0.14f)
                        .padding(horizontal = 28.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            progress = { if (progress <= 0f) 0.02f else progress },
                            color = Dv.accent, strokeWidth = 3.dp,
                            trackColor = Color.White.copy(alpha = 0.08f),
                            modifier = Modifier.size(62.dp),
                        )
                        Text(
                            "${(progress.coerceIn(0f, 1f) * 100).toInt()}",
                            color = Dv.label1, fontSize = 17f.sp, fontFamily = Dv.mono,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        if (quality.edge == 0) "按原片尺寸逐帧渲染" else "按 ${quality.label} 逐帧渲染",
                        color = Dv.label1, fontSize = Dv.Type.body.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "%.1f 秒 · 30 fps · 与预览同一套渲染".format(
                            if (liveEncoding && length.wechat) 3f else LiveFx.LOOP
                        ),
                        color = Dv.label3, fontSize = Dv.Type.micro.sp,
                    )
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier.height(34.dp).clip(RoundedCornerShape(Dv.rChip))
                            .background(Dv.Surface.raised)
                            .iosTap(pressDim = 0.6f) { stopFlag.set(true) }
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("取消", color = Dv.label2, fontSize = Dv.Type.label.sp)
                    }
                }
            }
        }

        // ---------- 清晰度选择 ----------
        // r118：原来是手搓的"只有上圆角、贴底通栏"的表，全仓最后一个。
        // 现在走 DvSheet —— 它自带入场、下滑关闭和越界阻尼。
        if (showQuality) {
            DvSheet(
                title = "导出清晰度",
                meta = quality.label,
                onDismiss = { showQuality = false },
            ) {
                Text(
                    "静帧按所选尺寸；视频长边最大 1440（再高只会变慢，看不出差别）。",
                    color = Dv.label3, fontSize = Dv.Type.micro.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter, top = 2.dp),
                )
                Spacer(Modifier.height(6.dp))
                LiveMovie.Quality.LIST.forEach { q ->
                    val on = q == quality
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(50.dp)
                            .clip(RoundedCornerShape(Dv.rBtn))
                            .background(if (on) Dv.Surface.flat else Color.Transparent)
                            .iosTap(pressDim = 0.6f) { quality = q; showQuality = false }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            q.label,
                            color = if (on) Dv.label1 else Dv.label2,
                            fontSize = Dv.Type.body.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            when (q.id) {
                                "orig" -> "按记录里的成片尺寸（上限 2560）"
                                "2048" -> "2048 px 长边"
                                "1440" -> "1440 px 长边"
                                else -> "1080 px 长边 · 最省时间"
                            },
                            color = Dv.label3, fontSize = Dv.Type.micro.sp,
                        )
                        Spacer(Modifier.weight(1f))
                        if (on) GlyphIcon(Glyph.Live, Dv.accent, 15.dp)
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

/**
 * 模式卡片。r118 起和主界面的"选中"语义一致：
 * **选中不用强调色铺底，只用面亮一级 + 一道琥珀描边**；琥珀留给真正的主操作。
 */
@Composable
private fun ModeChip(label: String, sub: String, active: Boolean, modifier: Modifier, onTap: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(Dv.rBtn))
            .background(if (active) Dv.Surface.raised else Dv.Surface.sunken)
            .border(
                1.dp,
                if (active) Dv.accent.copy(alpha = 0.55f) else Dv.Edge.idle,
                RoundedCornerShape(Dv.rBtn),
            )
            .iosTap(pressScale = 0.97f, pressDim = 0.85f, haptic = true) { onTap() }
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(
            label,
            color = if (active) Dv.label1 else Dv.label2,
            fontSize = Dv.Type.label.sp, fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(1.dp))
        Text(
            sub,
            color = if (active) Dv.label3 else Dv.label4,
            fontSize = Dv.Type.micro.sp, maxLines = 1,
        )
    }
}

@Composable
private fun RoundAction(
    modifier: Modifier, glyph: Glyph, label: String, enabled: Boolean, onClick: () -> Unit,
) {
    Row(
        modifier.height(50.dp)
            .cardSurface(radius = Dv.rBtn)
            .iosTap(enabled = enabled, pressScale = 0.96f, pressDim = 0.7f, haptic = true, onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(glyph, if (enabled) Dv.label2 else Dv.label4, 15.dp)
        Spacer(Modifier.width(7.dp))
        Text(
            label, color = if (enabled) Dv.label1 else Dv.label4,
            fontSize = Dv.Type.label.sp, fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * 主操作。琥珀实心 + [Dv.accentInk] 的字。
 *
 * 白字压琥珀只有 2.1:1 —— 在太阳底下基本看不见。深褐是 13:1，而且比纯黑温和。
 * 这条规则在 r114 的导出面板上踩过一次，这里不再重复。
 */
@Composable
private fun PrimaryAction(
    modifier: Modifier, glyph: Glyph, label: String, enabled: Boolean, onClick: () -> Unit,
) {
    Row(
        modifier.height(50.dp)
            .clip(RoundedCornerShape(Dv.rBtn))
            .background(
                if (enabled) Brush.verticalGradient(listOf(Color(0xFFFFC258), Dv.accent))
                else Brush.verticalGradient(listOf(Dv.Surface.raised, Dv.Surface.raised))
            )
            .iosTap(enabled = enabled, pressScale = 0.96f, pressDim = 0.9f, haptic = true, onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (enabled) Dv.accentInk else Dv.label4
        GlyphIcon(glyph, ink, 15.dp)
        Spacer(Modifier.width(7.dp))
        Text(label, color = ink, fontSize = Dv.Type.label.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * live 画面的自绘 View。
 *
 * 为什么不用 Compose 的 Canvas：这里要的是 60 fps、每帧只画一张位图 + 几层渐变，
 * 走 Compose 会把整页卷进重组；更重要的是**导出**要复用同一个绘制函数，
 * 自绘 View 的 onDraw 与软件 Canvas 完全同构，不存在"预览一套、成片一套"。
 */
private class LiveStageView(ctx: Context) : View(ctx) {
    var style: Int = LiveFx.VIEWFINDER
    var seed: Int = 0
    /** 成片里门洞的位置；带片边时取景器只显示门洞里的像。 */
    var gate: RectF? = null
    private var paused = false
    private var photo: Bitmap? = null
    private var lastPhoto: Bitmap? = null
    private var shownTick: Int = -1
    private var startNs = System.nanoTime()
    /** 暂停前已经播过的总时长（ns）。恢复时从这一刻接着走，不归零。 */
    private var elapsedNs = 0L
    private var lastT = 0f

    /**
     * 暂停 / 继续（r122）。
     *
     * 上一版的 `paused` 只有一个用途：编码时别抢 GPU —— 它把 invalidate 停掉，
     * 时间轴却按 `System.nanoTime()` 一路往前走，所以"暂停"之后画面会跳。
     * 那对编码无所谓（没人看），但用户手动暂停时就会看到"停下 → 再点 → 跳到别处"。
     *
     * 现在把时间当成一个可以被冻结的量：暂停时把已经走过的时长累进 [elapsedNs]，
     * 恢复时把起点重置到现在。停在哪一帧，就从哪一帧继续。
     */
    fun setPaused(p: Boolean) {
        if (paused == p) return
        val now = System.nanoTime()
        if (p) elapsedNs += now - startNs else startNs = now
        paused = p
        if (!p) invalidate()
    }

    fun setPhoto(b: Bitmap, tick: Int) {
        photo = b
        if (b !== lastPhoto || tick != shownTick) {
            lastPhoto = b
            shownTick = tick
            startNs = System.nanoTime()
            elapsedNs = 0L
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = photo ?: return
        val now = System.nanoTime()
        val t = ((elapsedNs + (if (paused) 0L else now - startNs)) / 1_000_000_000.0).toFloat()
        val tl = t % LiveFx.LOOP
        // 两条时间轴两种声音，各自落在自己的事件上：
        // 取景器是快门（CUT），观片台是灯箱开灯（LIGHT_ON 前 0.14 s）。
        // 导出的视频里是同一条音轨 —— 预览听到什么，成片就是什么。
        if (!paused) {
            if (tl < lastT) lastT = -1f
            if (style == LiveFx.VIEWFINDER) {
                if (lastT < ShutterSound.AT && tl >= ShutterSound.AT) ShutterSound.play(context)
            } else {
                if (lastT < LightboxSound.AT && tl >= LightboxSound.AT) LightboxSound.play(context)
            }
        }
        lastT = tl
        LiveFx.draw(canvas, width, height, style, t, p, seed, gate)
        if (isShown && !paused) postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        photo = null
    }
}
