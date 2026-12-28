package com.spektra.android

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 批量冲洗：把**当前这套设置**（胶片、相纸、片边、配方、尺寸与质量）一次套到选中的
 * 多张照片上，逐张从原片重新冲洗再写出。
 *
 * 手机上一卷 24/36 张，一张张改一张张导是最费的环节；这里不做"批量改参数"，
 * 只做"同一套设置跑很多张" —— 和暗房里一次配好药水、连续放一批相是同一件事。
 */
@Composable
fun BatchSheet(
    uris: List<Uri>,
    states: List<String>,
    running: Boolean,
    onPick: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    // [第 9 轮 P0-6 / §2.6.2] 根底 skin_panel_body 整机材质 + 60dp 同源金属页头；
    // 固定 header 与选图滚动视口物理分离，容器透明、缩略图 2dp 圆角 + 1dp track。
    SkinPageSurface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            SkinMetalHeader {
                val backRes = if (DvTheme.night.value) R.drawable.ic_sub_back_night
                              else R.drawable.ic_sub_back_day
                Box(Modifier.size(40.dp).semantics { contentDescription = "返回" }
                    .iosTap(pressDim = 0.7f, haptic = true,
                        onClick = { if (!running) onClose() }),
                    contentAlignment = Alignment.Center) {
                    Image(painterResource(backRes), contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text("批量冲洗", color = Dv.label1, fontSize = 20.sp,
                    fontFamily = Dv.nameSerif, fontWeight = FontWeight.Normal,
                    modifier = Modifier.weight(1f))
                if (uris.isNotEmpty()) Mono("${uris.size} 张", color = Dv.label2, size = 11f)
                Spacer(Modifier.width(8.dp))
                if (running) {
                    Text("停止", color = Dv.accentText, fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.iosTap(pressDim = 0.7f) { onStop() }
                            .padding(horizontal = 8.dp, vertical = 6.dp))
                } else {
                    Text("开始", color = if (uris.isNotEmpty()) Dv.accentText else Dv.label3,
                        fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.iosTap(enabled = uris.isNotEmpty(), pressDim = 0.7f) { onStart() }
                            .padding(horizontal = 8.dp, vertical = 6.dp))
                }
            }

            Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
                Column(Modifier.fillMaxSize()) {
                    Text(
                        "当前这套设置会原样套到每一张：胶片、相纸、片边、影调与配方。" +
                            "每张都从原片重新冲洗，不是复制第一张的结果。",
                        color = Dv.label3, fontSize = 12.sp, lineHeight = 18.sp,
                        modifier = Modifier.padding(start = Dv.Space.gutter, end = Dv.Space.gutter,
                            top = 16.dp, bottom = 12.dp),
                    )
                    Hairline(alpha = 0.07f)

                    if (uris.isEmpty()) {
                        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.Start) {
                                Text("还没有选照片", color = Dv.label1, fontSize = 22.sp,
                                    fontFamily = Dv.nameSerif, fontWeight = FontWeight.Normal)
                                Spacer(Modifier.height(6.dp))
                                Text("一次最多 50 张", color = Dv.label3, fontSize = 13.sp)
                                Spacer(Modifier.height(20.dp))
                                Box(Modifier.clip(RoundedCornerShape(3.dp))
                                    .border(1.dp, Dv.track.copy(alpha = 0.75f), RoundedCornerShape(3.dp))
                                    .iosTap(pressDim = 0.7f) { onPick() }
                                    .padding(horizontal = 18.dp, vertical = 10.dp)) {
                                    Text("选择照片", color = Dv.accentText, fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    } else {
                        LazyColumn(Modifier.weight(1f)) {
                            itemsIndexed(uris) { i, uri ->
                                val st = states.getOrNull(i) ?: "等待"
                                val thumb by produceState<Bitmap?>(null, uri) {
                                    value = withContext(Dispatchers.IO) {
                                        runCatching {
                                            ctx.contentResolver.openInputStream(uri)?.use {
                                                BitmapFactory.decodeStream(it)
                                            }
                                        }.getOrNull()
                                    }
                                }
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 64.dp)
                                        .padding(start = Dv.Space.gutter, end = Dv.Space.gutter),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(Modifier.width(56.dp).height(42.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .border(1.dp, Dv.track.copy(alpha = 0.55f), RoundedCornerShape(2.dp)),
                                        contentAlignment = Alignment.Center) {
                                        val b = thumb
                                        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(),
                                            contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                                        else Mono("%02d".format(i + 1), color = Dv.label3, size = 10f)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Text("照片 ${i + 1}", color = Dv.label1,
                                        fontSize = Dv.Type.body.sp, modifier = Modifier.weight(1f))
                                    Text(
                                        st,
                                        color = when {
                                            st.startsWith("已") -> Dv.label1
                                            st.startsWith("失败") -> Dv.red
                                            else -> Dv.label3
                                        },
                                        fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 210.dp),
                                    )
                                }
                                Hairline(alpha = 0.05f)
                            }
                        }
                        Hairline(alpha = 0.08f)
                        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Mono("共 ${uris.size} 张", color = Dv.label3, size = 11f)
                            Spacer(Modifier.weight(1f))
                            Text("重新选择", color = Dv.label2, fontSize = 12.sp,
                                modifier = Modifier.iosTap(pressDim = 0.6f) { if (!running) onPick() }
                                    .padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                    }
                }
            }
        }
    }
}

/**
 * 写一张 JPEG 到「照片 / Pictures/Deyva」，返回是否成功。
 *
 * IS_PENDING 是必须的：先建占位行再写，写完才置 0 —— 否则相册会在写入过程中
 * 索引到一张半截文件，缩略图就是灰的。
 */
fun saveJpegToGallery(ctx: Context, bmp: Bitmap, name: String): Boolean {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH,
            Environment.DIRECTORY_PICTURES + "/Deyva")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = ctx.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    return try {
        // 不用 `?: return false`：那样会跳过下面的清理，在相册里留下一个
        // IS_PENDING=1 的空条目（别的应用看不见，永远清不掉）。
        val out = resolver.openOutputStream(uri) ?: error("无法打开相册写入流")
        // compress 返回 false = 编码失败，文件是空的。以前这里不看返回值，
        // 只要流拿到了就报成功，用户会在相册里找到一张打不开的图。
        val encoded = out.use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        if (!encoded) error("JPEG 编码失败")
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        true
    } catch (t: Throwable) {
        runCatching { resolver.delete(uri, null, null) }
        false
    }
}
