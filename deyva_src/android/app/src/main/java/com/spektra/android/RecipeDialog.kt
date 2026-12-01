package com.spektra.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip

/**
 * 配方三张表（[r112] 整组重写）。
 *
 * 上一版是三个 Material `AlertDialog` + `OutlinedTextField`：居中卡片、圆角 28dp 的
 * 输入框、白底焦点环。这一代界面是直角、无色相、只用 1px 线的语言 —— 一个圆角输入框
 * 出现在正中间，和整套界面没有任何共同点。
 *
 * 现在三张表都走 [DvSheet]（贴底、拇指区），输入框是自己画的一条底线：
 * 空白时是 1px 的 12% 白，有焦点时变亮，光标是白的。没有框、没有填充 ——
 * 文字直接写在一条线上，和面板里那些读数是一回事。
 */

/** 单行输入：1px 底线 + 白字。焦点/非焦点的差别只在线的亮度。 */
@Composable
private fun DvField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String = "",
    modifier: Modifier = Modifier,
) {
    // [r114] 输入框从"一条底线"改成**圆角填充框**。
    // 底线输入框是上一代"表格"语言的产物：它把输入框读成一个"待填写的空行"。
    // 圆角填充框读起来是一个"可以碰的物件"—— 和这一代所有其他控件同族。
    Box(
        modifier.fillMaxWidth().height(48.dp)
            .clip(RoundedCornerShape(Dv.rBtn))
            .background(Dv.Surface.flat)
            .border(1.dp,
                Color.White.copy(alpha = if (value.isEmpty()) 0.08f else 0.20f),
                RoundedCornerShape(Dv.rBtn))
            .padding(horizontal = 15.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(placeholder, color = Dv.label4, fontSize = 15.sp)
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = Dv.label1, fontSize = 15.sp),
            cursorBrush = SolidColor(Dv.accent),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 保存配方：让用户起个名字。
 *
 * 名字默认取「胶片 + 相纸」，用户直接点保存就能用；想区分同胶片的不同调法再改。
 * 同名保存 = 覆盖该条（由 RecipeStore.add 保证），所以用户改了几个参数再存同名，
 * 不会堆出一串重名条目。
 */
@Composable
fun SaveRecipeDialog(defaultName: String, liquid: LiquidSource? = null,
                     onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(defaultName.take(40)) }
    DvSheet("保存配方", meta = "${name.length}/40", liquid = liquid, onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = Dv.Space.gutter)) {
            Text("把当前这一整套设置存到本机，重开 App 也还在。同名会覆盖之前那条。",
                color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp)
            Spacer(Modifier.height(10.dp))
            DvField(name, { name = it.take(40) }, placeholder = "给这套设置起个名字")
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DvGhostButton("取消") { onDismiss() }
            Spacer(Modifier.weight(1f))
            DvPrimaryButton("保存", enabled = name.isNotBlank()) {
                if (name.isNotBlank()) onSave(name.trim())
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/**
 * 我的配方：应用 / 改名 / 删除。
 *
 * 点整行 = 应用（最高频动作，点按区最大）；右侧 ✎ 改名、✕ 删除。
 * 删除不做二次确认 —— 配方重存一次成本很低，二确认反而挡住高频的"试完就删"。
 */
@Composable
fun RecipeListDialog(
    recipes: List<RecipeStore.Recipe>,
    liquid: LiquidSource? = null,
    onDismiss: () -> Unit,
    onApply: (RecipeStore.Recipe) -> Unit,
    onRename: (RecipeStore.Recipe) -> Unit,
    onDelete: (RecipeStore.Recipe) -> Unit,
) {
    DvSheet("我的配方", meta = "%d 套".format(recipes.size), liquid = liquid, onDismiss = onDismiss) {
        if (recipes.isEmpty()) {
            Text("暂无配方，可在「更多」中保存当前设置。",
                color = Dv.label3, fontSize = 11.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = Dv.Space.gutter, vertical = 10.dp))
        } else {
            // 高度上限交给 DvSheet，这里只限制列表本身：配方多了滚列表，表头不动。
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
                items(recipes, key = { it.id }) { r ->
                    Row(
                        Modifier.fillMaxWidth()
                            .iosTap(pressDim = 0.85f, haptic = true) { onApply(r) }
                            .padding(start = 18.dp, end = 6.dp)
                            .height(52.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(r.name, color = Dv.label1, fontSize = 13.sp,
                                fontWeight = FontWeight.Medium, maxLines = 1)
                            Spacer(Modifier.height(2.dp))
                            Text(runtimeLabel(r.at), color = Dv.label3, fontSize = 11.sp)
                        }
                        // 改名 / 删除：40dp 触控区（原来 ~24dp，很容易点错行）
                        Box(Modifier.size(40.dp)
                            .iosTap(pressDim = 0.5f) { onRename(r) },
                            contentAlignment = Alignment.Center) {
                            Text("✎", color = Dv.label2, fontSize = 15.sp)
                        }
                        Box(Modifier.size(40.dp)
                            .iosTap(pressDim = 0.5f) { onDelete(r) },
                            contentAlignment = Alignment.Center) {
                            Text("✕", color = Dv.red, fontSize = 15.sp)
                        }
                    }
                    Hairline(alpha = 0.06f)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter)) {
            DvGhostButton("关闭") { onDismiss() }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** 重命名对话框：只改名字，不动快照。 */
@Composable
fun RenameRecipeDialog(current: String, liquid: LiquidSource? = null,
                       onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by remember { mutableStateOf(current.take(40)) }
    DvSheet("配方改名", meta = "${name.length}/40", liquid = liquid, onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = Dv.Space.gutter)) {
            DvField(name, { name = it.take(40) }, placeholder = "新的名字")
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DvGhostButton("取消") { onDismiss() }
            Spacer(Modifier.weight(1f))
            DvPrimaryButton("确定", enabled = name.isNotBlank()) {
                if (name.isNotBlank()) onRename(name.trim())
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** 相对时间：今天只显示时分，更早显示月日。配方列表不需要精确到秒。 */
private fun runtimeLabel(at: Long): String {
    if (at <= 0L) return ""
    val now = System.currentTimeMillis()
    val d = java.util.Calendar.getInstance().apply { timeInMillis = at }
    val today = java.util.Calendar.getInstance()
    val sameDay = d.get(java.util.Calendar.YEAR) == today.get(java.util.Calendar.YEAR) &&
        d.get(java.util.Calendar.DAY_OF_YEAR) == today.get(java.util.Calendar.DAY_OF_YEAR)
    val hh = "%02d".format(d.get(java.util.Calendar.HOUR_OF_DAY))
    val mm = "%02d".format(d.get(java.util.Calendar.MINUTE))
    val days = (now - at) / 86_400_000L
    return when {
        sameDay -> "今天 $hh:$mm"
        days < 7 -> "$days 天前"
        else -> "${d.get(java.util.Calendar.MONTH) + 1} 月 ${d.get(java.util.Calendar.DAY_OF_MONTH)} 日"
    }
}
