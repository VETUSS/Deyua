package com.spektra.android

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.media.ExifInterface
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.Deflater

val Orange = Color(0xFFFF9500)

// ===== 导出选项 =====
enum class ExportFormat(val label: String, val ext: String) {
    JPEG("JPEG", "jpg"), PNG("PNG", "png"), TIFF("TIFF", "tiff"), UHDR_JPEG("HDR JPEG", "jpg")
}
val EXPORT_COLOR_SPACES = listOf("sRGB", "Display P3")  // Display P3 导出会嵌入 ICC，相册按 P3 正确显示
val EXPORT_SIZES = listOf("全尺寸", "2048", "1600", "1280")

// 配方 = 格式+色彩 预设组合
data class Recipe(val name: String, val format: ExportFormat, val color: String, val cctf: Boolean)

val RECIPES = listOf(
    Recipe("JPEG · sRGB", ExportFormat.JPEG, "sRGB", true),
    Recipe("JPEG · Display P3", ExportFormat.JPEG, "Display P3", true),
    Recipe("PNG · sRGB", ExportFormat.PNG, "sRGB", true),
    Recipe("TIFF 16位 · sRGB", ExportFormat.TIFF, "sRGB", true),
)

// ===== 冲洗/导出进度 =====
data class ProgressStep(val label: String, var done: Boolean = false, var active: Boolean = false)

// ===== 导出面板 =====
// iOS 分段胶囊：父级用 panel 分组背景，选中项橙色填充（选中态不单靠颜色，仍保留文字与字重）
@Composable
fun SegChip(label: String, sel: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(10.dp)).background(if (sel) Orange else Color.Transparent)
        .clickable { onClick() }.padding(horizontal = 14.dp, vertical = 7.dp)) {
        Text(label, color = if (sel) Color.White else Ios.label2, fontSize = 12.sp, maxLines = 1,
             overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
             fontWeight = if (sel) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal)
    }
}

@Composable
fun ExportPanel(
    imgName: String, sourceW: Int, sourceH: Int,
    onExport: (ExportFormat, String, String, Int, Int, () -> Unit) -> Unit,  // saveDest: 0=照片 1=文件 2=共享
    onClose: () -> Unit,
) {
    var format by remember { mutableStateOf(ExportFormat.JPEG) }
    var size by remember { mutableStateOf(0) }      // 全尺寸
    var color by remember { mutableStateOf("sRGB") }
    var quality by remember { mutableStateOf(100) }
    var saveDest by remember { mutableIntStateOf(0) }  // 0=照片 1=文件 2=共享
    var showing by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().background(Ios.panelRaised).padding(vertical = 10.dp)) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("导出", color = Color.White, fontSize = 17.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("$imgName · 1张", color = Ios.label2, fontSize = 13.sp)
            Spacer(Modifier.width(12.dp))
            Text("×", color = Ios.label2, fontSize = 18.sp, modifier = Modifier.clickable { onClose() })
        }
        // 配方（分组胶囊底 2×2，与格式/尺寸/色彩统一：选中橙色填充）
        Text("配方", color = Ios.label2, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).clip(RoundedCornerShape(12.dp)).background(Ios.panel)) {
            Column(Modifier.padding(4.dp)) {
                RECIPES.chunked(2).forEachIndexed { ri, row ->
                    Row(Modifier.fillMaxWidth().padding(top = if (ri > 0) 4.dp else 0.dp)) {
                        row.forEach { r ->
                            val sel = format == r.format && color == r.color
                            Box(
                                Modifier.weight(1f).padding(end = if (row.indexOf(r) < row.lastIndex) 4.dp else 0.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (sel) Orange else Color.Transparent)
                                    .clickable { format = r.format; color = r.color; quality = if (r.format == ExportFormat.PNG || r.format == ExportFormat.TIFF) 100 else quality }
                                    .padding(horizontal = 6.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(r.name, color = if (sel) Color.White else Ios.label2, fontSize = 11.sp, maxLines = 1,
                                     overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                     fontWeight = if (sel) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal)
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        // 格式（分段胶囊：自适应宽度完整显示英文全称，不挤压、不截断；空间充足时舒展排开）
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("格式", color = Ios.label2, fontSize = 12.sp); Spacer(Modifier.weight(1f))
            Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Ios.panel)) {
                ExportFormat.values().forEachIndexed { i, f ->
                    val sel = f == format
                    Box(
                        Modifier.padding(start = if (i == 0) 0.dp else 4.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (sel) Orange else Color.Transparent)
                            .clickable { format = f }.padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(f.label, color = if (sel) Color.White else Ios.label2, fontSize = 12.sp, maxLines = 1,
                             overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
                             fontWeight = if (sel) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal)
                    }
                }
            }
        }
        if (format == ExportFormat.UHDR_JPEG) {
            Text("HDR：以 sRGB 全尺寸主图 + HDR gain map 导出，HDR 屏显示高动态、普通屏回退 SDR", color = Ios.label3, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
        }
        // 尺寸（HDR JPEG 固定全尺寸，隐藏）
        if (format != ExportFormat.UHDR_JPEG) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("尺寸", color = Ios.label2, fontSize = 12.sp); Spacer(Modifier.weight(1f))
                Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Ios.panel)) {
                    EXPORT_SIZES.forEachIndexed { i, s -> SegChip(s, i == size) { size = i } }
                }
            }
            val targetW = if (size == 0) sourceW else minOf(sourceW, size)
            val targetH = (sourceH.toLong() * targetW / maxOf(1, sourceW)).toInt()
            Text("${targetW} × $targetH · ${"%.1f".format(targetW * targetH / 1e6f)} MP", color = Ios.label3, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 14.dp))
        }
        // 色彩（HDR JPEG 主图固定 sRGB，隐藏）
        if (format != ExportFormat.UHDR_JPEG) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("色彩", color = Ios.label2, fontSize = 12.sp); Spacer(Modifier.weight(1f))
                Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Ios.panel)) {
                    EXPORT_COLOR_SPACES.forEach { c -> SegChip(c, c == color) { color = c } }
                }
            }
        }
        // 质量
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("质量", color = Ios.label2, fontSize = 12.sp); Spacer(Modifier.weight(1f))
            Text("$quality", color = Color.White, fontSize = 13.sp)
        }
        Slider(value = quality.toFloat(), onValueChange = { quality = it.toInt() }, valueRange = 1f..100f,
               modifier = Modifier.padding(horizontal = 14.dp))
        // 存储到
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("存储到", color = Ios.label2, fontSize = 12.sp); Spacer(Modifier.weight(1f))
            Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Ios.panel)) {
                SegChip("照片", saveDest == 0) { saveDest = 0 }
                SegChip("文件", saveDest == 1) { saveDest = 1 }
                SegChip("共享", saveDest == 2) { saveDest = 2 }
            }
        }
        Text("每种尺寸都从原件重新冲洗。冲洗期间请保持 Deyva 打开。", color = Ios.label3, fontSize = 10.sp,
             modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.Center) {
            Box(Modifier.clip(RoundedCornerShape(16.dp)).background(Orange).clickable {
                showing = true
                onExport(format, color, EXPORT_SIZES[size], quality, saveDest) { showing = false }
            }.padding(horizontal = 64.dp, vertical = 14.dp)) {
                Text(if (saveDest == 2) "导出并共享" else "导出", color = Color.White, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            }
        }
    }
    if (showing) {
        Text("正在导出…", color = Ios.blue, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
    }
}

// ===== 真实编码 =====
object Exporter {
    // ---- 色彩配置嵌入（复刻 host/output.cpp make_icc + icc_for）----
    // 标准 Display P3 primaries → XYZ(D50)，行主序，与 host display_p3_space() 一致。
    // 引擎 Android 输出 P3 编码即基于此色域；嵌入 ICC 后相册/系统按 P3 正确解释，预览(sRGB)与导出(P3)各自正确。
    private val displayP3ToXyzD50 = doubleArrayOf(
        0.5151215, 0.2919769, 0.1571045,
        0.2411957, 0.6922455, 0.0665588,
        -0.0010529, 0.0418854, 0.7840729)

    // 返回需嵌入的 ICC；sRGB 省略（系统默认按 sRGB 解释）
    private fun iccFor(colorSpace: String): ByteArray? = when (colorSpace) {
        "Display P3" -> buildIccV2("Display P3", displayP3ToXyzD50)
        else -> null
    }

    private fun buildIccV2(description: String, toXyzD50: DoubleArray): ByteArray {
        fun put32(b: ByteArrayOutputStream, v: Int) {
            b.write((v ushr 24) and 0xFF); b.write((v ushr 16) and 0xFF); b.write((v ushr 8) and 0xFF); b.write(v and 0xFF)
        }
        fun put16(b: ByteArrayOutputStream, v: Int) { b.write((v ushr 8) and 0xFF); b.write(v and 0xFF) }
        fun put15(b: ByteArrayOutputStream, v: Double) { put32(b, Math.round(v * 65536.0).toInt()) }
        data class Tag(val sig: String, val data: ByteArray)
        val tags = ArrayList<Tag>()
        run {   // desc（textDescription，仿 host：ASCII + 空 unicode 段）
            val d = ByteArrayOutputStream()
            d.write("desc".toByteArray()); put32(d, 0)
            put32(d, description.length + 1); d.write(description.toByteArray()); d.write(0)
            put32(d, 0); put32(d, 0)
            put16(d, 0); d.write(0); d.write(ByteArray(67))
            tags.add(Tag("desc", d.toByteArray()))
        }
        run {   // cprt
            val text = "No copyright, use freely"
            val d = ByteArrayOutputStream()
            d.write("text".toByteArray()); put32(d, 0)
            put32(d, text.length + 1); d.write(text.toByteArray()); d.write(0)
            tags.add(Tag("cprt", d.toByteArray()))
        }
        fun xyzTag(x: Double, y: Double, z: Double): ByteArray {
            val d = ByteArrayOutputStream()
            d.write("XYZ ".toByteArray()); put32(d, 0)
            put15(d, x); put15(d, y); put15(d, z)
            return d.toByteArray()
        }
        tags.add(Tag("wtpt", xyzTag(0.9642, 1.0, 0.8249)))
        tags.add(Tag("rXYZ", xyzTag(toXyzD50[0], toXyzD50[3], toXyzD50[6])))
        tags.add(Tag("gXYZ", xyzTag(toXyzD50[1], toXyzD50[4], toXyzD50[7])))
        tags.add(Tag("bXYZ", xyzTag(toXyzD50[2], toXyzD50[5], toXyzD50[8])))
        run {   // rTRC：sRGB transfer 的 encoded→linear 曲线（1024 点），gTRC/bTRC 共享
            val n = 1024
            val d = ByteArrayOutputStream()
            d.write("curv".toByteArray()); put32(d, 0)
            put32(d, n)
            for (i in 0 until n) {
                val lin = srgbDecode(i.toDouble() / (n - 1))
                val v = Math.round(Math.max(0.0, Math.min(1.0, lin)) * 65535.0).toInt()
                put16(d, v)
            }
            tags.add(Tag("rTRC", d.toByteArray()))
        }
        tags.add(Tag("gTRC", ByteArray(0)))
        tags.add(Tag("bTRC", ByteArray(0)))

        val body = ByteArrayOutputStream()
        val places = ArrayList<IntArray>()
        val table = 128 + 4 + tags.size * 12
        var sharedCurve = 0
        for (t in tags) {
            if (t.sig == "gTRC" || t.sig == "bTRC") { places.add(intArrayOf(sharedCurve, t.data.size)); continue }
            val at = table + body.size()
            if (t.sig == "rTRC") sharedCurve = at
            body.write(t.data)
            while (body.size() % 4 != 0) body.write(0)
            places.add(intArrayOf(at, t.data.size))
        }
        val out = ByteArrayOutputStream()
        put32(out, table + body.size())   // size
        put32(out, 0)                      // CMM
        put32(out, 0x02100000)             // v2.1
        out.write("mntrRGB XYZ ".toByteArray())
        put16(out, 2000); put16(out, 1); put16(out, 1); put16(out, 0); put16(out, 0); put16(out, 0)
        out.write("acsp".toByteArray())
        put32(out, 0); put32(out, 0); put32(out, 0); put32(out, 0)
        put32(out, 0); put32(out, 0)
        put32(out, 0)                       // perceptual intent
        put15(out, 0.9642); put15(out, 1.0); put15(out, 0.8249)  // PCS illuminant
        put32(out, 0)                       // creator
        while (out.size() < 128) out.write(0)
        put32(out, tags.size)
        for (i in tags.indices) {
            out.write(tags[i].sig.toByteArray())
            put32(out, places[i][0]); put32(out, places[i][1])
        }
        out.write(body.toByteArray())
        return out.toByteArray()
    }

    private fun srgbDecode(v: Double): Double {
        val max = 0.0031308 * 12.92
        return if (max >= v) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
    }

    // JPEG 嵌 ICC：APP2 "ICC_PROFILE" 段，插在 SOI(FFD8) 之后
    private fun embedIccJpeg(jpeg: ByteArray, icc: ByteArray): ByteArray {
        if (jpeg.size < 4 || (jpeg[0].toInt() and 0xFF) != 0xFF || (jpeg[1].toInt() and 0xFF) != 0xD8) return jpeg
        val payloadLen = 12 + 2 + icc.size   // "ICC_PROFILE\0" + seq + count
        val seg = ByteArrayOutputStream()
        seg.write(0xFF); seg.write(0xE2)
        seg.write((payloadLen + 2) ushr 8); seg.write(payloadLen + 2)  // APP 段长含自身
        seg.write("ICC_PROFILE".toByteArray()); seg.write(0)
        seg.write(1); seg.write(1)            // seq, count
        seg.write(icc)
        return ByteArrayOutputStream().apply {
            write(jpeg, 0, 2)
            seg.writeTo(this)
            write(jpeg, 2, jpeg.size - 2)
        }.toByteArray()
    }

    // PNG 嵌 iCCP：profileName\0 + method(0) + zlib-deflate ICC，插在 IEND 前
    private fun embedIccPng(png: ByteArray, icc: ByteArray): ByteArray {
        val iend = indexOfIEND(png)
        if (iend < 0) return png
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, false)
        val comp = ByteArrayOutputStream()
        deflater.setInput(icc); deflater.finish()
        val buf = ByteArray(256)
        while (!deflater.finished()) { val n = deflater.deflate(buf); comp.write(buf, 0, n) }
        deflater.end()
        val chunk = ByteArrayOutputStream().apply {
            write("ICC".toByteArray()); write(0); write(0)
            comp.writeTo(this)
        }.toByteArray()
        val crc = CRC32().apply { update("iCCP".toByteArray(Charsets.US_ASCII)); update(chunk) }.value
        val header = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(chunk.size); put("iCCP".toByteArray(Charsets.US_ASCII))
        }.array()
        val tail = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(crc.toInt()).array()
        return ByteArrayOutputStream().apply {
            write(png, 0, iend)
            write(header); write(chunk); write(tail)
            write(png, iend, png.size - iend)
        }.toByteArray()
    }

    // 渲染全尺寸结果 -> 编码(带配方元数据) -> 保存。quality 仅 JPEG 有效；PNG/TIFF 无损。
    // metadata：胶片/相纸/曝光/颗粒/光晕/防光晕/冲洗日期 等成片配方详情
    // 返回 Pair(是否成功, 实际扩展名)。
    fun encodeAndSave(
        ctx: Context, bmp: Bitmap, format: ExportFormat, colorSpace: String, quality: Int,
        saveToPhotos: Boolean, imgName: String, metadata: String
    ): Pair<Boolean, String> {
        var ext = format.ext
        try {
            var bytes: ByteArray
            when (format) {
                ExportFormat.JPEG -> {
                    val bos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos)
                    var j = bos.toByteArray()
                    iccFor(colorSpace)?.let { j = embedIccJpeg(j, it) }
                    bytes = applyExif(j, metadata)
                }
                ExportFormat.PNG -> {
                    val bos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
                    var p = bos.toByteArray()
                    iccFor(colorSpace)?.let { p = embedIccPng(p, it) }
                    bytes = applyPngText(p, "Deyva", metadata)
                }
                ExportFormat.TIFF -> bytes = tiffEncode(bmp, 16, iccFor(colorSpace))
                ExportFormat.UHDR_JPEG -> bytes = ByteArray(0) // 不应走到：HDR JPEG 走独立渲染+封装分支
            }
            val name = "$imgName.$ext"
            if (saveToPhotos) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/$ext")
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SpektraLab")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    } else {
                        @Suppress("DEPRECATION")
                        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                        val f = File(dir, "SpektraLab/$name"); f.parentFile?.mkdirs()
                        put(MediaStore.Images.Media.DATA, f.absolutePath)
                    }
                }
                val resolver = ctx.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false to ext
                resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return false to ext
                if (Build.VERSION.SDK_INT >= 29) {
                    values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
            } else {
                val dir = ctx.getExternalFilesDir(null)?.let { File(it, "SpektraLab") } ?: return false to ext
                dir.mkdirs()
                FileOutputStream(File(dir, name)).use { it.write(bytes) }
            }
            return true to ext
        } catch (e: Exception) {
            Diagnostics.log("export", "编码/保存失败: ${e.message}")
            return false to ext
        }
    }

    // 供共享导出调用的 TIFF 字节编码（公开包装）
    fun tiffBytes(bmp: Bitmap, bits: Int): ByteArray = tiffEncode(bmp, bits)

    /** 保存任意字节流（如 Ultra HDR JPEG）到照片或文件。 */
    fun saveBytes(ctx: Context, bytes: ByteArray, ext: String, saveToPhotos: Boolean, name: String): Boolean {
        return try {
            val fname = "$name.$ext"
            if (saveToPhotos) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fname)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/$ext")
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SpektraLab")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    } else {
                        @Suppress("DEPRECATION")
                        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                        val f = File(dir, "SpektraLab/$fname"); f.parentFile?.mkdirs()
                        put(MediaStore.Images.Media.DATA, f.absolutePath)
                    }
                }
                val resolver = ctx.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
                resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return false
                if (Build.VERSION.SDK_INT >= 29) {
                    values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                true
            } else {
                val dir = ctx.getExternalFilesDir(null)?.let { File(it, "SpektraLab") } ?: return false
                dir.mkdirs()
                FileOutputStream(File(dir, fname)).use { it.write(bytes) }
                true
            }
        } catch (e: Exception) {
            Diagnostics.log("export", "保存(HDR)失败: ${e.message}")
            false
        }
    }

    // 给 JPEG 写入成片元数据（胶片/相纸/参数/冲洗日期）——通过 ExifInterface 追加到 EXIF
    private fun applyExif(jpeg: ByteArray, metadata: String): ByteArray {
        return runCatching {
            val now = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.CHINA).format(Date())
            val tmp = File.createTempFile("spektra_exif", ".jpg")
            try {
                tmp.writeBytes(jpeg)
                val exif = ExifInterface(tmp)
                exif.setAttribute(ExifInterface.TAG_MAKE, "Deyva")
                exif.setAttribute(ExifInterface.TAG_MODEL, "胶片模拟冲洗")
                exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Deyva")
                exif.setAttribute(ExifInterface.TAG_DATETIME, now)
                exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, now)
                exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, metadata)
                exif.saveAttributes()
                tmp.readBytes()
            } finally { tmp.delete() }
        }.getOrElse { jpeg }
    }

    // 给 PNG 追加 tEXt 文本块（keyword=SpektraLab，含成片配方）
    private fun applyPngText(png: ByteArray, keyword: String, text: String): ByteArray {
        return runCatching {
            // 找 IEND chunk（结尾 12 字节：00 00 00 00 49 45 4E 44 AE 42 60 82）
            if (png.size < 8) return png
            val iend = indexOfIEND(png)
            if (iend < 0) return png
            val kw = keyword.toByteArray(Charsets.UTF_8)
            val txt = text.toByteArray(Charsets.UTF_8)
            val chunk = ByteArrayOutputStream().apply {
                write(kw); write(0); write(txt)
            }.toByteArray()
            val crc = CRC32().apply { update("tEXt".toByteArray(Charsets.US_ASCII)); update(chunk) }.value
            val header = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
                putInt(chunk.size); put("tEXt".toByteArray(Charsets.US_ASCII))
            }.array()
            val tail = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(crc.toInt()).array()
            // 在 IEND 前插入 tEXt
            ByteArrayOutputStream().apply {
                write(png, 0, iend)
                write(header); write(chunk); write(tail)
                write(png, iend, png.size - iend)
            }.toByteArray()
        }.getOrElse { png }
    }

    private fun indexOfIEND(png: ByteArray): Int {
        // PNG 由 8 字节签名 + 若干 chunk；IEND 是最后一个 chunk(12 字节)。从尾往前找 49 45 4E 44
        for (i in png.size - 4 downTo 8) {
            if (png[i] == 0x49.toByte() && png[i + 1] == 0x45.toByte() && png[i + 2] == 0x4E.toByte() && png[i + 3] == 0x44.toByte()) {
                return i - 4 // 返回 IEND 数据区前的字节偏移（IEND 的 length 字段起始）
            }
        }
        return -1
    }

    // 手写 TIFF 编码器（uncompressed RGB，16 位深，II little-endian）。icc 非空时写入 InterColorProfile(34675) 标签。
    private fun tiffEncode(bmp: Bitmap, bits: Int, icc: ByteArray? = null): ByteArray {
        val w = bmp.width; val h = bmp.height
        val spp = 3; val bps = bits; val bytesPerSample = bps / 8
        val stripBytes = w * h * spp * bytesPerSample
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val data = ByteBuffer.allocate(stripBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (p in px) {
            val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
            if (bps == 16) {
                data.putShort((r * 257).toShort()); data.putShort((g * 257).toShort()); data.putShort((b * 257).toShort())
            } else {
                data.put(r.toByte()); data.put(g.toByte()); data.put(b.toByte())
            }
        }
        val nEntries = 13 + (if (icc != null) 1 else 0)
        val ifdOffset = 8
        val bitsOffset = ifdOffset + 2 + 12 * nEntries + 4
        val resOffset = bitsOffset + 6
        val dataOffset = resOffset + 16
        val iccOffset = if (icc != null) dataOffset + stripBytes else 0
        val total = if (icc != null) iccOffset + icc!!.size else dataOffset + stripBytes
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("II".toByteArray()); buf.putShort(42); buf.putInt(ifdOffset)
        buf.putShort(nEntries.toShort())
        fun entry(tag: Int, type: Int, count: Int, value: Int) {
            buf.putShort(tag.toShort()); buf.putShort(type.toShort()); buf.putInt(count)
            val bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            if (type == 3 && count == 1) { bytes.putShort(value.toShort()); }
            else bytes.putInt(value)
            buf.put(bytes.array())
        }
        entry(256, 4, 1, w)                       // ImageWidth LONG
        entry(257, 4, 1, h)                       // ImageLength LONG
        entry(258, 3, 3, bitsOffset)              // BitsPerSample SHORT[3]
        entry(259, 3, 1, 1)                       // Compression = none
        entry(262, 3, 1, 2)                       // Photometric = RGB
        entry(273, 4, 1, dataOffset)              // StripOffsets
        entry(277, 3, 1, spp)                     // SamplesPerPixel
        entry(278, 4, 1, h)                       // RowsPerStrip
        entry(279, 4, 1, stripBytes)              // StripByteCounts
        entry(282, 5, 1, resOffset)               // XResolution RATIONAL
        entry(283, 5, 1, resOffset + 8)           // YResolution RATIONAL
        entry(296, 3, 1, 2)                       // ResolutionUnit = inch
        entry(284, 3, 1, 1)                       // PlanarConfig = chunky
        if (icc != null) entry(34675, 7, icc.size, iccOffset)  // InterColorProfile UNDEFINED
        buf.putInt(0)                              // next IFD
        buf.putShort(bps.toShort()); buf.putShort(bps.toShort()); buf.putShort(bps.toShort())  // bits per sample
        // resolution rationals (72/1)
        buf.putInt(72); buf.putInt(1); buf.putInt(72); buf.putInt(1)
        buf.put(data.array())
        if (icc != null) buf.put(icc)
        return buf.array()
    }
}

// ===== 写文件 Uri 辅助（诊断用）=====
fun buildUri(): Uri? = null
