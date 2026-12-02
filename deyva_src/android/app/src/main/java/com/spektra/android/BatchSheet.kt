package com.spektra.android

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
    Box(Modifier.fillMaxSize().background(Dv.root)) {
        Column(Modifier.fillMaxSize()) {
            // [r113] 和相册 / 观片台 / 导出同一根屏级栏：返回 · 标题 · 右侧一个动词。
            DvScreenBar(
                "批量冲洗",
                meta = if (uris.isEmpty()) null else "${uris.size} 张",
                onBack = { if (!running) onClose() },
            ) {
                if (running) {
                    Box(Modifier.height(34.dp).border(1.dp, Dv.accent.copy(alpha = 0.55f))
                        .iosTap(pressDim = 0.7f) { onStop() }
                        .padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                        Text("停止", color = Dv.accent, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                    }
                } else {
                    DvPrimaryButton("开始", enabled = uris.isNotEmpty()) { onStart() }
                }
            }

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
                            fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Text("一次最多 50 张", color = Dv.label3, fontSize = 13.sp)
                        Spacer(Modifier.height(20.dp))
                        DvPrimaryButton("选择照片") { onPick() }
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(uris) { i, _ ->
                        val st = states.getOrNull(i) ?: "等待"
                        Row(
                            Modifier.fillMaxWidth().height(48.dp)
                                .padding(start = Dv.Space.gutter, end = Dv.Space.gutter),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Mono("%02d".format(i + 1), color = Dv.label3, size = 11f,
                                modifier = Modifier.width(30.dp))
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
