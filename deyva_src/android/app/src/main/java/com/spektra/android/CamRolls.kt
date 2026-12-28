package com.spektra.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as GeomSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 胶卷。
 *
 * ## 为什么要有"卷"这一层
 *
 * 胶片相机拍的不是一张张孤立的照片，而是一卷：装卷、拍满、取出、冲洗。这层结构
 * 决定了三件在单张照片模型下做不到的事：
 *
 *  1. **每卷有自己的胶片型号**。同一台机器里可以同时躺着 Portra 400 和 Tri-X 的卷，
 *     冲洗时各按各的曲线走 —— 而不是"现在界面选的是哪支，所有照片就都是哪支"。
 *  2. **拍满一卷才进柜**，但**随时可以只冲其中几张**。卷是容器，不是流程锁。
 *  3. 卷可以命名、可以倒出来看、可以删。它是一份可以拿在手上的实物。
 *
 * ## 存储
 *
 * ```
 * filesDir/rolls/
 *   rolls.json              卷索引（名称、胶片、张数、每帧元数据）
 *   r<ts>/f_<ts>.<ext>      这一卷的底片
 * ```
 *
 * 索引写在临时文件再 rename：中途被杀进程也不会留下一份半截 JSON 把整柜卷读没。
 */
data class RollFrame(
    val id: String,
    /** 卷目录内的文件名。 */
    val file: String,
    val ts: Long,
    val w: Int,
    val h: Int,
    val iso: Int = 0,
    val shutterNs: Long = 0L,
    val ev: Int = 0,
    /** 已经送去冲洗过（只是标记，不删底片）。 */
    val dev: Boolean = false,
    /** 同一枪的 RAW（DNG 文件名，在同一个卷目录里）。没有就是 null。 */
    val raw: String? = null,
    /** r82.1：同一枪的 16-bit 原始底片（JXL，照搬 Photon native 出图）。没有就是 null。 */
    val raw16: String? = null,
    /**
     * r153：这一张实际用的胶片/相纸（逐张覆盖卷的设置）。
     * null = 跟随所在卷（旧卷、没临时改过胶片的所有照片都是 null）。
     * 冲洗时优先用这两个，回退到卷的 stock/print。
     */
    val film: String? = null,
    val print: String? = null,
) {
    val shutterText: String get() = CamRulerSpec.shutterLabel(shutterNs.toFloat())
    val sizeText: String
        get() = if (w > 0 && h > 0) {
            val mp = w.toLong() * h / 1_000_000.0
            if (mp >= 10) "${mp.roundToInt()}MP" else String.format(Locale.US, "%.1fMP", mp)
        } else "—"
}

data class FilmRoll(
    val id: String,
    val name: String,
    /** 这一卷装的胶片（[FILM_VARIANTS] 的 id）。 */
    val stock: String,
    /** 这一卷对应的相纸。 */
    val print: String,
    val capacity: Int,
    val created: Long,
    val frames: List<RollFrame>,
) {
    val count: Int get() = frames.size
    val full: Boolean get() = count >= capacity
    val stockLabel: String get() = FILM_VARIANTS.firstOrNull { it.id == stock }?.label ?: stock
    val printLabel: String get() = PRINT_VARIANTS.firstOrNull { it.id == print }?.label ?: print
    val lastTs: Long get() = frames.maxOfOrNull { it.ts } ?: created

    /** 卷身上那一小条色标：按厂牌取色，一眼能分出 Kodak / Fuji / CineStill / 黑白。 */
    val tint: Color get() = when {
        stock.startsWith("kodak_vision3") || stock == "kodak_2383" -> Color(0xFFB23A1E)
        stock.startsWith("kodak") -> Color(0xFFE8B22A)
        stock.startsWith("fujifilm") -> Color(0xFF3E9E63)
        stock.startsWith("cinestill") -> Color(0xFFD8392B)
        stock.startsWith("ilford") -> Color(0xFF8C8C93)
        else -> Color(0xFF7A5BD6)
    }
}

// ================================================================ 存储

object RollStore {

    private const val ROOT = "rolls"
    private const val INDEX = "rolls.json"

    fun root(ctx: Context): File = File(ctx.filesDir, ROOT).apply { mkdirs() }

    fun dirOf(ctx: Context, rollId: String): File = File(root(ctx), rollId).apply { mkdirs() }

    fun fileOf(ctx: Context, roll: FilmRoll, frame: RollFrame): File =
        File(dirOf(ctx, roll.id), frame.file)

    // ---------------------------------------------------------------- 读写

    @Synchronized
    fun load(ctx: Context): List<FilmRoll> {
        val f = File(root(ctx), INDEX)
        if (!f.exists() || f.length() < 4L) return emptyList()
        return runCatching {
            val arr = JSONObject(f.readText()).optJSONArray("rolls") ?: JSONArray()
            val out = ArrayList<FilmRoll>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val fa = o.optJSONArray("frames") ?: JSONArray()
                val frames = ArrayList<RollFrame>(fa.length())
                for (k in 0 until fa.length()) {
                    val fo = fa.optJSONObject(k) ?: continue
                    val name = fo.optString("f")
                    if (name.isEmpty()) continue
                    // 底片文件被系统清理工具删掉时不把整卷读挂：这一帧直接跳过
                    if (!File(dirOf(ctx, o.optString("id")), name).exists()) continue
                    frames += RollFrame(
                        id = fo.optString("id", name),
                        file = name,
                        ts = fo.optLong("ts"),
                        w = fo.optInt("w"),
                        h = fo.optInt("h"),
                        iso = fo.optInt("iso"),
                        shutterNs = fo.optLong("sh"),
                        ev = fo.optInt("ev"),
                        dev = fo.optBoolean("dev", false),
                        raw = fo.optString("raw", "").takeIf { it.isNotEmpty() },
                        film = fo.optString("film", "").takeIf { it.isNotEmpty() },
                        print = fo.optString("print", "").takeIf { it.isNotEmpty() },
                    )
                }
                out += FilmRoll(
                    id = o.optString("id"),
                    name = o.optString("name", "未命名"),
                    stock = o.optString("stock", "kodak_portra_400"),
                    print = o.optString("print", "kodak_portra_endura"),
                    capacity = o.optInt("cap", 36).coerceIn(1, 72),
                    created = o.optLong("created"),
                    frames = frames.sortedBy { it.ts },
                )
            }
            out
        }.getOrElse {
            Diagnostics.log("roll", "索引读取失败：${it.javaClass.simpleName}")
            emptyList()
        }
    }

    @Synchronized
    fun save(ctx: Context, rolls: List<FilmRoll>) {
        runCatching {
            val arr = JSONArray()
            for (r in rolls) {
                val fa = JSONArray()
                for (fr in r.frames) {
                    fa.put(JSONObject().apply {
                        put("id", fr.id)
                        put("f", fr.file)
                        put("ts", fr.ts)
                        put("w", fr.w); put("h", fr.h)
                        put("iso", fr.iso)
                        put("sh", fr.shutterNs)
                        put("ev", fr.ev)
                        put("dev", fr.dev)
                        fr.raw?.let { put("raw", it) }
                        fr.film?.let { put("film", it) }
                        fr.print?.let { put("print", it) }
                    })
                }
                arr.put(JSONObject().apply {
                    put("id", r.id); put("name", r.name)
                    put("stock", r.stock); put("print", r.print)
                    put("cap", r.capacity); put("created", r.created)
                    put("frames", fa)
                })
            }
            val text = JSONObject().put("version", 1).put("rolls", arr).toString()
            val dir = root(ctx)
            val tmp = File(dir, "$INDEX.tmp")
            tmp.writeText(text)
            val dst = File(dir, INDEX)
            if (dst.exists()) dst.delete()
            if (!tmp.renameTo(dst)) { dst.writeText(text); tmp.delete() }
        }.onFailure { Diagnostics.log("roll", "索引写入失败：${it.javaClass.simpleName}") }
    }

    // ---------------------------------------------------------------- 变更

    /** 新建一卷。编号按现有卷数往后排，名称可改。 */
    fun newRoll(
        ctx: Context,
        rolls: List<FilmRoll>,
        stock: String,
        print: String,
        capacity: Int,
    ): Pair<List<FilmRoll>, FilmRoll> {
        val seq = rolls.size + 1
        // id 只要求在这台机器上唯一：同一毫秒连开两卷时把时间戳往后推一格，
        // 否则两卷会共用一个目录、索引也会互相覆盖。
        var stamp = System.currentTimeMillis()
        while (rolls.any { it.id == "r$stamp" }) stamp++
        val roll = FilmRoll(
            id = "r$stamp",
            name = String.format(Locale.US, "第 %02d 卷", seq),
            stock = stock,
            print = print,
            capacity = capacity.coerceIn(1, 72),
            created = System.currentTimeMillis(),
            frames = emptyList(),
        )
        dirOf(ctx, roll.id)
        val out = rolls + roll
        save(ctx, out)
        Diagnostics.log("roll", "新卷 ${roll.name} · ${roll.stockLabel} · 每卷 ${roll.capacity} 张")
        return out to roll
    }

    /**
     * 给某一帧挂上它的 RAW 文件名。
     *
     * DNG 有时比 JPEG 晚几百毫秒落地，所以这条要在帧已经进卷之后再补 ——
     * 不影响张数、不动顺序，只把文件名记上。
     */
    @Synchronized
    fun attachRaw(ctx: Context, rolls: List<FilmRoll>, frameId: String, rawName: String): List<FilmRoll> {
        val out = rolls.map { r ->
            if (r.frames.none { it.id == frameId }) r
            else r.copy(frames = r.frames.map { f -> if (f.id == frameId) f.copy(raw = rawName) else f })
        }
        save(ctx, out)
        return out
    }

    /** r82.1：16-bit JXL 原始底片归位（晚于 JPEG 落地时走这条）。 */
    @Synchronized
    fun attachRaw16(ctx: Context, rolls: List<FilmRoll>, frameId: String, raw16Name: String): List<FilmRoll> {
        val out = rolls.map { r ->
            if (r.frames.none { it.id == frameId }) r
            else r.copy(frames = r.frames.map { f -> if (f.id == frameId) f.copy(raw16 = raw16Name) else f })
        }
        save(ctx, out)
        return out
    }

    @Synchronized
    fun append(ctx: Context, rolls: List<FilmRoll>, rollId: String, frame: RollFrame): List<FilmRoll> {
        // 连点快门的兜底：上一张刚好把这一卷拍满时，这一张不能再挤进那个"36 张"的罐子，
        // 当场另起一卷接住它（沿用同一支胶片/相纸、同一卷长）。
        val target = rolls.firstOrNull { it.id == rollId }
        if (target != null && target.full) {
            val (list, fresh) = newRoll(ctx, rolls, target.stock, target.print, target.capacity)
            val out = list.map { r -> if (r.id == fresh.id) r.copy(frames = listOf(frame)) else r }
            save(ctx, out)
            Diagnostics.log("roll", "上一卷已满 · 第 ${fresh.count} 张进了新卷 ${fresh.name}")
            return out
        }
        val out = rolls.map { r ->
            if (r.id != rollId) r else r.copy(frames = (r.frames + frame).sortedBy { it.ts })
        }
        save(ctx, out)
        return out
    }

    /**
     * r153：换掉某一卷装的胶片/相纸（"装进本卷"）。
     * 只改卷头、不动已拍的帧 —— 那些帧若当时用了逐张覆盖，仍按自己的胶片冲洗。
     */
    @Synchronized
    fun setStock(ctx: Context, rolls: List<FilmRoll>, rollId: String, stock: String, print: String): List<FilmRoll> {
        val out = rolls.map { if (it.id == rollId) it.copy(stock = stock, print = print) else it }
        save(ctx, out)
        Diagnostics.log("roll", "换片 ${rolls.firstOrNull { it.id == rollId }?.name} → $stock / $print")
        return out
    }

    fun rename(ctx: Context, rolls: List<FilmRoll>, rollId: String, name: String): List<FilmRoll> {
        val n = name.trim().ifEmpty { "未命名" }.take(24)
        val out = rolls.map { if (it.id == rollId) it.copy(name = n) else it }
        save(ctx, out)
        return out
    }

    fun removeFrames(ctx: Context, rolls: List<FilmRoll>, rollId: String, ids: Set<String>): List<FilmRoll> {
        val roll = rolls.firstOrNull { it.id == rollId } ?: return rolls
        roll.frames.filter { it.id in ids }.forEach { runCatching { fileOf(ctx, roll, it).delete() } }
        val out = rolls.map { if (it.id == rollId) it.copy(frames = it.frames.filter { f -> f.id !in ids }) else it }
        save(ctx, out)
        return out
    }

    fun removeRoll(ctx: Context, rolls: List<FilmRoll>, rollId: String): List<FilmRoll> {
        runCatching { dirOf(ctx, rollId).deleteRecursively() }
        val out = rolls.filterNot { it.id == rollId }
        save(ctx, out)
        return out
    }

    fun markDeveloped(ctx: Context, rolls: List<FilmRoll>, rollId: String, ids: Set<String>): List<FilmRoll> {
        val out = rolls.map { r ->
            if (r.id != rollId) r
            else r.copy(frames = r.frames.map { if (it.id in ids) it.copy(dev = true) else it })
        }
        save(ctx, out)
        return out
    }

    /**
     * 从相册往这一卷里加照片（"增加"）。
     *
     * 立刻把字节复制进卷目录：Photo Picker 给的读权限只在这一段有效，而且卷是要
     * 长期存活的 —— 留一个 content:// 在索引里，重开 App 就是一堆打不开的格子。
     */
    fun importInto(ctx: Context, rolls: List<FilmRoll>, rollId: String, uris: List<Uri>): List<FilmRoll> {
        var out = rolls
        for (u in uris) {
            val bytes = runCatching {
                ctx.contentResolver.openInputStream(u)?.use { it.readBytes() }
            }.getOrNull() ?: continue
            if (bytes.isEmpty()) continue
            val name = runCatching {
                ctx.contentResolver.query(u, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                }
            }.getOrNull().orEmpty()
            val ext = name.substringAfterLast('.', "jpg").lowercase().let {
                if (it in listOf("jpg", "jpeg", "png", "heic", "heif", "webp", "tif", "tiff", "bmp", "dng")) it else "jpg"
            }
            val ts = System.currentTimeMillis()
            val f = File(dirOf(ctx, rollId), "f_${ts}_${(100..999).random()}.$ext")
            val wrote = runCatching { f.writeBytes(bytes) }.isSuccess
            if (!wrote) continue
            val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, b)
            out = append(
                ctx, out, rollId,
                RollFrame(
                    id = "f_$ts", file = f.name, ts = ts,
                    w = b.outWidth.coerceAtLeast(0), h = b.outHeight.coerceAtLeast(0),
                )
            )
        }
        return out
    }

    // ---------------------------------------------------------------- 解码

    /** 解码一帧到指定长边（带 EXIF 方向）。缩略图和看大图都走它。 */
    fun decode(f: File, edge: Int): Bitmap? = runCatching {
        if (!f.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= edge) sample *= 2
        val raw = BitmapFactory.decodeFile(
            f.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return null
        val deg = runCatching {
            val ex = android.media.ExifInterface(f.absolutePath)
            when (ex.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        }.getOrDefault(0)
        if (deg == 0) raw else {
            val out = Bitmap.createBitmap(
                raw, 0, 0, raw.width, raw.height,
                Matrix().apply { postRotate(deg.toFloat()) }, true
            )
            if (out !== raw) raw.recycle()
            out
        }
    }.getOrNull()
}

/** 卷内缩略图的内存缓存：来回翻卷不用反复解码 48MP 的底片。 */
private object RollThumbCache {
    private const val MAX = 48
    private val map = object : LinkedHashMap<String, Bitmap>(MAX, 0.75f, true) {
        // 只把最旧的条目挤出去，**不 recycle**：Compose 可能还在画它，回收一张
        // 正在使用的位图就是 "trying to use a recycled bitmap" 崩溃。API 26+ 的
        // 位图在 native 堆上，交给 GC 就够。
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean =
            size > MAX
    }

    fun get(key: String): Bitmap? = synchronized(map) { map[key] }

    fun put(key: String, b: Bitmap) {
        synchronized(map) { map[key] = b }
    }
}

@Composable
internal fun rememberFrameBitmap(file: File, edge: Int): Bitmap? {
    val key = "${file.absolutePath}@$edge@${file.lastModified()}"
    val bmp by produceState<Bitmap?>(RollThumbCache.get(key), key) {
        if (value != null) return@produceState
        val b = withContext(Dispatchers.IO) { RollStore.decode(file, edge) }
        if (b != null) RollThumbCache.put(key, b)
        value = b
    }
    return bmp
}

// ================================================================ 卷筒图案

/**
 * 一卷胶卷的样子：暗金属罐体 + 一圈厂牌色带 + 从侧面吐出来的片头（带齿孔）。
 *
 * 拍满的卷改成"倒出来的状态"：片头收进去、罐口封上一圈红箍；还在拍的那一卷
 * 罐口有一粒琥珀色的小灯。
 */
private fun DrawScope.drawRollCan(
    tint: Color,
    label: String,
    count: Int,
    capacity: Int,
    full: Boolean,
    current: Boolean,
) {
    val w = size.width
    val h = size.height
    val canW = w * 0.60f
    val top = h * 0.10f
    val bot = h * 0.90f
    val bodyH = bot - top
    val r = canW * 0.13f

    // 片头：只在"还能拍"的卷上吐出来
    if (!full) {
        val th = bodyH * 0.30f
        val ty = top + bodyH * 0.30f
        val tongue = Path().apply {
            moveTo(canW * 0.86f, ty)
            lineTo(w * 0.99f, ty + th * 0.10f)
            lineTo(w * 0.99f, ty + th * 1.02f)
            lineTo(canW * 0.86f, ty + th)
            close()
        }
        drawPath(tongue, Color(0xFF2A2724))
        drawPath(tongue, Color(0xFF6B635A).copy(alpha = 0.55f), style = Stroke(1f))
        // 齿孔：上下各一排，胶片最认得出来的一处细节
        val holeW = (w - canW * 0.86f) * 0.10f
        val holeH = th * 0.13f
        var x = canW * 0.90f
        while (x < w * 0.96f) {
            drawRoundRect(
                Color(0xFF0A0908).copy(alpha = 0.9f),
                Offset(x, ty + th * 0.13f),
                GeomSize(holeW, holeH),
                CornerRadius(holeH * 0.3f),
            )
            drawRoundRect(
                Color(0xFF0A0908).copy(alpha = 0.9f),
                Offset(x, ty + th * 0.74f),
                GeomSize(holeW, holeH),
                CornerRadius(holeH * 0.3f),
            )
            x += holeW * 2.1f
        }
    }

    // 罐体
    drawRoundRect(
        brush = Brush.horizontalGradient(
            0f to Color(0xFF151416),
            0.16f to Color(0xFF3A383E),
            0.48f to Color(0xFF232227),
            1f to Color(0xFF100F11),
        ),
        topLeft = Offset(canW * 0.06f, top),
        size = GeomSize(canW * 0.88f, bodyH),
        cornerRadius = CornerRadius(r, r),
    )
    // 厂牌色带
    val bandTop = top + bodyH * 0.30f
    val bandH = bodyH * 0.40f
    drawRect(
        brush = Brush.verticalGradient(
            0f to tint.copy(alpha = 0.92f),
            0.5f to tint,
            1f to tint.copy(alpha = 0.72f),
        ),
        topLeft = Offset(canW * 0.06f, bandTop),
        size = GeomSize(canW * 0.88f, bandH),
    )
    // 色带上的暗字
    run {
        val paint = canPaint
        paint.color = android.graphics.Color.argb(210, 18, 16, 14)
        paint.textSize = min(bandH * 0.40f, canW * 0.20f)
        paint.textAlign = android.graphics.Paint.Align.CENTER
        val nc = drawContext.canvas.nativeCanvas
        val save = nc.save()
        nc.save()
        val maxW = canW * 0.80f
        var txt = label
        while (txt.length > 3 && paint.measureText(txt) > maxW) txt = txt.dropLast(1)
        nc.drawText(txt, canW * 0.5f, bandTop + bandH * 0.58f, paint)
        nc.restoreToCount(save)
    }
    // 罐口 / 罐底
    drawRoundRect(
        Color(0xFF57545C), Offset(canW * 0.12f, top - bodyH * 0.03f),
        GeomSize(canW * 0.76f, bodyH * 0.09f), CornerRadius(r * 0.5f, r * 0.5f)
    )
    drawRoundRect(
        Color(0xFF151416), Offset(canW * 0.12f, bot - bodyH * 0.05f),
        GeomSize(canW * 0.76f, bodyH * 0.08f), CornerRadius(r * 0.5f, r * 0.5f)
    )
    // 罐体上那道窄高光
    drawRoundRect(
        Color.White.copy(alpha = 0.10f),
        Offset(canW * 0.16f, top + bodyH * 0.06f),
        GeomSize(canW * 0.07f, bodyH * 0.86f),
        CornerRadius(canW * 0.035f, canW * 0.035f),
    )

    // 张数：罐底刻一圈小格，拍一张亮一格
    if (capacity in 1..48) {
        val tickW = (canW * 0.76f) / capacity
        for (i in 0 until capacity) {
            drawRect(
                color = if (i < count) tint.copy(alpha = 0.95f) else Color.White.copy(alpha = 0.10f),
                topLeft = Offset(canW * 0.12f + i * tickW, bot + bodyH * 0.005f),
                size = GeomSize(tickW * 0.62f, bodyH * 0.022f),
            )
        }
    }

    // 拍完的卷：罐口封红箍
    if (full) {
        drawRoundRect(
            color = Color(0xFF9E2B20).copy(alpha = 0.9f),
            topLeft = Offset(canW * 0.10f, top + bodyH * 0.02f),
            size = GeomSize(canW * 0.80f, bodyH * 0.06f),
            cornerRadius = CornerRadius(r * 0.4f, r * 0.4f),
        )
    }
    // 正在拍的那一卷：罐口一粒琥珀灯
    if (current && !full) {
        drawCircle(CamSkin.amber, radius = bodyH * 0.035f, center = Offset(canW * 0.78f, top + bodyH * 0.10f))
        drawCircle(
            CamSkin.amber.copy(alpha = 0.28f), radius = bodyH * 0.075f,
            center = Offset(canW * 0.78f, top + bodyH * 0.10f),
        )
    }
}

private val canPaint = android.graphics.Paint().apply {
    isAntiAlias = true
    typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
}

// ================================================================ 胶卷柜

/**
 * 胶卷柜：所有卷平铺在一页上。
 *
 * 拍满的卷和还在拍的那一卷都在这里 —— "不是非得拍完才能打开一卷"。正在拍的那卷
 * 罐口亮着一粒灯，拍满的卷罐口封了红箍，一眼就能分出来。
 */
@Composable
fun RollsPage(
    rolls: List<FilmRoll>,
    capacity: Int,
    onOpenRoll: (String) -> Unit,
    onNewRoll: () -> Unit,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val current = rolls.lastOrNull { !it.full }
    CamPageFrame(
        title = "胶卷柜",
        subtitle = "每卷 $capacity 张 · 拍满自动换新卷 · 任何时候都能打开一卷挑照片冲洗",
        onBack = onBack,
        trailing = { PageChip("新卷", false) { Feel.toggle(ctx); onNewRoll() } },
    ) {
        if (rolls.isEmpty()) {
            Spacer(Modifier.height(40.dp))
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("暂无胶卷", color = CamSkin.inkDim, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    "按一次快门就会装进第一卷。每卷有独立的胶片型号，冲洗时各按各的曲线走。",
                    color = CamSkin.inkFaint, fontSize = 9.5.sp, lineHeight = 14.sp,
                )
            }
            return@CamPageFrame
        }

        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "共 ${rolls.size} 卷 · 底片 ${rolls.sumOf { it.count }} 张",
                color = CamSkin.inkFaint, fontSize = 9.sp,
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (current != null) "在拍：${current.name}" else "所有卷都拍满了",
                color = if (current != null) CamSkin.amber.copy(alpha = 0.85f) else CamSkin.inkFaint,
                fontSize = 9.sp,
            )
        }
        Spacer(Modifier.height(6.dp))

        // 每行 4 卷 —— 横屏下正好一屏能看到两排，不用翻很久
        rolls.reversed().chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                for (r in row) {
                    RollCard(
                        roll = r,
                        isCurrent = current?.id == r.id,
                        modifier = Modifier.weight(1f),
                        onOpen = { Feel.tap(ctx); onOpenRoll(r.id) },
                    )
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(10.dp))
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun RollCard(
    roll: FilmRoll,
    isCurrent: Boolean,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
) {
    Column(
        modifier
            .padding(horizontal = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isCurrent) CamSkin.orange.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.035f))
            .border(
                1.dp,
                if (isCurrent) CamSkin.orange.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.05f),
                RoundedCornerShape(12.dp),
            )
            .iosTap(haptic = true) { onOpen() }
            .padding(8.dp),
    ) {
        // 罐子按**正方形画布**画，再乘 0.8 才是罐体高度 —— 罐体高宽比约 1.33，
        // 和真 135 暗盒差不多。r140 之前这里是固定 104dp 高：卡片只有 76dp 宽，
        // 罐子被拉成 45×83 的细条，一眼就是"比例失调"。改成跟宽度走，卡片多宽
        // 罐子就多大，换屏也不变形。
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
            drawRollCan(
                tint = roll.tint,
                label = roll.stockLabel.substringBefore(" ").uppercase(Locale.US),
                count = roll.count,
                capacity = roll.capacity,
                full = roll.full,
                current = isCurrent,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            roll.name,
            color = if (isCurrent) CamSkin.amber else CamSkin.ink,
            fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        )
        Text(
            "${roll.count}/${roll.capacity} · ${roll.stockLabel}",
            color = CamSkin.inkFaint, fontSize = 8.sp, maxLines = 1,
        )
    }
}

// ================================================================ 卷内

/**
 * 一卷摊开的样子：像一条片头拉出来的 135 底片。
 *
 * 点一张 = 选中（要冲要删就靠这一步），长按 = 看大图。**不需要拍完**：任何时候
 * 进来都能挑几张送去冲洗，剩下的留在卷里。
 */
@Composable
fun RollDetailPage(
    roll: FilmRoll,
    onBack: () -> Unit,
    onRename: (String) -> Unit,
    onAddPhotos: (List<Uri>) -> Unit,
    onDevelop: (List<RollFrame>) -> Unit,
    onDeleteFrames: (Set<String>) -> Unit,
    onDeleteRoll: () -> Unit,
) {
    val ctx = LocalContext.current
    var sel by remember(roll.id) { mutableStateOf<Set<String>>(emptySet()) }
    var preview by remember(roll.id) { mutableStateOf<RollFrame?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var confirmingRoll by remember { mutableStateOf(false) }

    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia(36)
    ) { uris ->
        if (uris.isNotEmpty()) onAddPhotos(uris)
    }

    CamPageFrame(
        title = roll.name,
        subtitle = "${roll.stockLabel} · 相纸 ${roll.printLabel} · ${roll.count}/${roll.capacity} 张" +
            if (roll.full) " · 已拍完" else "",
        onBack = onBack,
        trailing = { PageChip("改名", false) { renaming = true } },
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PageChip("添加照片", false) { picker.launch(
                androidx.activity.result.PickVisualMediaRequest(
                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                )
            ) }
            Spacer(Modifier.width(8.dp))
            PageChip("全选", false) { sel = roll.frames.map { it.id }.toSet() }
            if (sel.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                PageChip("清空选择", false) { sel = emptySet() }
            }
            Spacer(Modifier.weight(1f))
            Text(
                "点选 · 长按看大图",
                color = CamSkin.inkFaint, fontSize = 8.5.sp,
            )
        }
        Spacer(Modifier.height(8.dp))

        if (roll.frames.isEmpty()) {
            Spacer(Modifier.height(20.dp))
            Text(
                "本卷暂无底片，请拍摄或从相册导入。",
                color = CamSkin.inkFaint, fontSize = 10.sp, lineHeight = 15.sp,
            )
        }
        // 每行 6 格。横屏下一屏就能看完整卷 36 张，不用来回滚。
        roll.frames.chunked(6).forEachIndexed { rowIdx, row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEachIndexed { i, f ->
                    FrameTile(
                        roll = roll,
                        frame = f,
                        number = rowIdx * 6 + i + 1,
                        selected = f.id in sel,
                        modifier = Modifier.weight(1f),
                        onTap = {
                            Feel.tap(ctx)
                            sel = if (f.id in sel) sel - f.id else sel + f.id
                        },
                        onLong = { Feel.detent(ctx); preview = f },
                    )
                    Spacer(Modifier.width(5.dp))
                }
                repeat(6 - row.size) { Spacer(Modifier.weight(1f)); Spacer(Modifier.width(5.dp)) }
            }
            Spacer(Modifier.height(5.dp))
        }

        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val picked = roll.frames.filter { it.id in sel }
            Text(
                if (picked.isEmpty()) "没选照片" else "已选 ${picked.size} 张",
                color = if (picked.isEmpty()) CamSkin.inkFaint else CamSkin.amber,
                fontSize = 10.sp,
            )
            Spacer(Modifier.width(12.dp))
            PageChip(
                if (picked.isEmpty()) "冲洗" else "冲洗 ${picked.size} 张",
                picked.isNotEmpty(),
                enabled = picked.isNotEmpty(),
            ) { onDevelop(picked) }
            Spacer(Modifier.width(8.dp))
            PageChip("删除", false, enabled = picked.isNotEmpty()) {
                if (picked.isNotEmpty()) confirmingDelete = true
            }
            Spacer(Modifier.weight(1f))
            PageChip("删除整卷", false) { confirmingRoll = true }
        }
        Spacer(Modifier.height(26.dp))
    }

    // ---- 看大图 ----
    preview?.let { f ->
        val file = RollStore.fileOf(ctx, roll, f)
        val bmp = rememberFrameBitmap(file, 1800)
        Box(
            Modifier.fillMaxSize().background(Color(0xF6080706))
                .pointerInput(Unit) {
                    awaitPointerEventScope { while (true) { awaitPointerEvent().changes.forEach { it.consume() } } }
                }
        ) {
            val b = bmp
            if (b != null) {
                Image(
                    b.asImageBitmap(), "底片",
                    Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 12.dp),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("正在解码…", color = CamSkin.inkFaint, fontSize = 11.sp)
                }
            }
            Row(
                Modifier.align(Alignment.TopStart).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundKey("‹", 36.dp, glyphSize = 20.sp) { preview = null }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(roll.name, color = CamSkin.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${f.sizeText} · ISO ${if (f.iso > 0) f.iso else "—"} · ${f.shutterText}" +
                            (if (f.ev != 0) " · EV ${String.format(Locale.US, "%+.1f", f.ev / 3f)}" else ""),
                        color = CamSkin.inkFaint, fontSize = 8.5.sp,
                    )
                }
            }
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PageChip("删除此张", false) {
                    onDeleteFrames(setOf(f.id))
                    preview = null
                }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.height(40.dp).clip(RoundedCornerShape(12.dp))
                        .background(CamSkin.orange)
                        .iosTap(haptic = true) {
                            preview = null
                            onDevelop(listOf(f))
                        }
                        .padding(horizontal = 22.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "冲洗这张", color = Color(0xFF1A1008), fontSize = 13.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
                    )
                }
            }
            DvBackHandler { preview = null }
        }
    }

    if (renaming) {
        var text by remember { mutableStateOf(roll.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            containerColor = CamSkin.bodyDeep,
            title = { Text("输入卷名", color = CamSkin.ink, fontSize = 14.sp) },
            text = {
                OutlinedTextField(
                    value = text, onValueChange = { if (it.length <= 24) text = it },
                    singleLine = true,
                    label = { Text("卷名", color = CamSkin.inkFaint, fontSize = 11.sp) },
                )
            },
            confirmButton = {
                TextButton({
                    onRename(text)
                    renaming = false
                }) { Text("保存", color = CamSkin.orange) }
            },
            dismissButton = {
                TextButton({ renaming = false }) { Text("取消", color = CamSkin.inkDim) }
            },
        )
    }
    if (confirmingDelete) {
        val n = roll.frames.count { it.id in sel }
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            containerColor = CamSkin.bodyDeep,
            title = { Text("删除 $n 张底片？", color = CamSkin.ink, fontSize = 14.sp) },
            text = {
                Text(
                    "底片文件将一并删除且不可恢复，已冲洗的成片不受影响。",
                    color = CamSkin.inkFaint, fontSize = 10.5.sp, lineHeight = 15.sp,
                )
            },
            confirmButton = {
                TextButton({
                    onDeleteFrames(sel)
                    sel = emptySet()
                    confirmingDelete = false
                }) { Text("删除", color = Color(0xFFFF6B5E)) }
            },
            dismissButton = {
                TextButton({ confirmingDelete = false }) { Text("保留", color = CamSkin.inkDim) }
            },
        )
    }
    if (confirmingRoll) {
        AlertDialog(
            onDismissRequest = { confirmingRoll = false },
            containerColor = CamSkin.bodyDeep,
            title = { Text("删除整卷「${roll.name}」？", color = CamSkin.ink, fontSize = 14.sp) },
            text = {
                Text(
                    "整卷 ${roll.count} 张底片将一并删除且不可恢复。",
                    color = CamSkin.inkFaint, fontSize = 10.5.sp, lineHeight = 15.sp,
                )
            },
            confirmButton = {
                TextButton({
                    confirmingRoll = false
                    onDeleteRoll()
                }) { Text("删除", color = Color(0xFFFF6B5E)) }
            },
            dismissButton = {
                TextButton({ confirmingRoll = false }) { Text("保留", color = CamSkin.inkDim) }
            },
        )
    }
}

@Composable
private fun FrameTile(
    roll: FilmRoll,
    frame: RollFrame,
    number: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onTap: () -> Unit,
    onLong: () -> Unit,
) {
    val ctx = LocalContext.current
    val file = remember(roll.id, frame.file) { RollStore.fileOf(ctx, roll, frame) }
    val bmp = rememberFrameBitmap(file, 320)
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF151317))
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) CamSkin.orange else Color.White.copy(alpha = 0.07f),
                RoundedCornerShape(6.dp),
            )
            .pointerInput(frame.id) {
                detectTapGestures(onTap = { onTap() }, onLongPress = { onLong() })
            },
    ) {
        val b = bmp
        if (b != null) {
            Image(
                b.asImageBitmap(), "第 $number 张",
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            )
        }
        // 片号：像 135 底片边上的边码
        Text(
            number.toString().padStart(2, '0'),
            color = Color.White.copy(alpha = 0.75f),
            fontSize = 7.sp, fontFamily = FontFamily.Monospace,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 3.dp, bottom = 2.dp),
        )
        if (frame.dev) {
            Text(
                "已冲", color = CamSkin.amber.copy(alpha = 0.9f), fontSize = 6.5.sp,
                modifier = Modifier.align(Alignment.TopStart).padding(start = 3.dp, top = 2.dp),
            )
        }
        // 这张同时有 DNG：角上标一下，冲洗只吃 JPEG，RAW 是留给别的软件解的原料
        if (frame.raw != null) {
            Text(
                "RAW", color = CamSkin.orangeHi.copy(alpha = 0.9f), fontSize = 6.5.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 3.dp, bottom = 2.dp),
            )
        }
        if (selected) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(3.dp)
                    .size(13.dp).clip(RoundedCornerShape(3.dp))
                    .background(CamSkin.orange),
                contentAlignment = Alignment.Center,
            ) {
                Text("✓", color = Color(0xFF1A1008), fontSize = 8.sp, fontWeight = FontWeight.Black)
            }
        }
    }
}
