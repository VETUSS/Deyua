package com.spektra.android

/**
 * 捐赠入口与首次进入提示（r171.9.52）。
 *
 * 文案遵循主流开源项目的得体写法（参考 GNU 维护者须知 / WebCodex / pyvideotrans / Lemmy）：
 *  - 交代"谁在请你、为什么"：一人业余维护、免费、无广告
 *  - 条件句把决定权交回用户："如果它帮你省了时间…"
 *  - 明确边界：完全自愿、不捐不影响任何功能、赞助不换功能优先级
 *  - 给替代贡献路径：Star / 反馈 / 分享
 *  - 按钮用"以后再说"而非"拒绝"
 *
 * 显示时机：每次版本更新后的首次进入（SharedPreferences 按 versionCode 记录），只弹一次。
 */

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.spektra.android.R

private const val PREF_DONATE_VERSION = "donate_shown_version"

/** 当前版本是否还没显示过捐赠提示。显示后调用 [markDonateShown] 落盘。 */
fun shouldShowDonate(ctx: Context): Boolean {
    val prefs = ctx.getSharedPreferences("lab_prefs", Context.MODE_PRIVATE)
    val shown = prefs.getInt(PREF_DONATE_VERSION, -1)
    val cur = runCatching {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
    }.getOrDefault(-1)
    return cur > 0 && shown != cur
}

fun markDonateShown(ctx: Context) {
    val prefs = ctx.getSharedPreferences("lab_prefs", Context.MODE_PRIVATE)
    val cur = runCatching {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
    }.getOrDefault(-1)
    prefs.edit().putInt(PREF_DONATE_VERSION, cur).apply()
}

/** 捐赠提示的正文（首次进入弹窗 / 更多页共用）。 */
object DonateCopy {
    const val TITLE = "关于 Deyva"
    const val BODY =
        "Deyva 是我一个人在业余时间开发的胶片摄影工具，免费、开源、无广告、无追踪。\n" +
        "如果它帮你留住了一些照片，或者让拍照这件事更有趣一点，欢迎请我喝杯咖啡。\n" +
        "完全自愿，不捐也不影响任何功能；点个 Star、反馈一个问题、分享给朋友，同样是很实在的帮助。"
    const val FINEPRINT =
        "赞赏是对开发者个人的自愿支持，不购买任何功能或服务，也不影响功能优先级。此提示每个版本只出现一次。"
    const val ACTION = "看看赞赏方式"
    const val DISMISS = "以后再说"
}

/**
 * 首次提示的简短版：只有文案，不放二维码（二维码在二级捐赠页）。
 * 这样首屏不超 DvSheet 高度，两个按钮都在屏内可见。
 */
@Composable
fun DonateIntro(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 12.dp)) {
        Text(DonateCopy.BODY, color = Dv.label2, fontSize = 13.sp, lineHeight = 20.sp)
        Spacer(Modifier.height(12.dp))
        Text(DonateCopy.FINEPRINT, color = Dv.label3, fontSize = 11.sp, lineHeight = 16.sp)
    }
}

/**
 * 捐赠内容：两张二维码 + 文案。供首次提示框和更多页复用。
 */
@Composable
fun DonateContent(modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = Dv.Space.gutter, vertical = 8.dp),
    ) {
        Text(DonateCopy.BODY, color = Dv.label2, fontSize = 13.sp, lineHeight = 20.sp)
        Spacer(Modifier.height(20.dp))

        Text("微信赞赏", color = Dv.label1, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Image(
            painter = painterResource(R.drawable.donate_wechat),
            contentDescription = "微信赞赏二维码",
            modifier = Modifier.align(Alignment.CenterHorizontally)
                .size(168.dp).clip(RoundedCornerShape(Dv.rCard)),
            contentScale = ContentScale.Fit,
        )
        Spacer(Modifier.height(20.dp))

        Text("支付宝", color = Dv.label1, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Image(
            painter = painterResource(R.drawable.donate_alipay),
            contentDescription = "支付宝收款二维码",
            modifier = Modifier.align(Alignment.CenterHorizontally)
                .size(168.dp).clip(RoundedCornerShape(Dv.rCard)),
            contentScale = ContentScale.Fit,
        )
        Spacer(Modifier.height(20.dp))

        Text(DonateCopy.FINEPRINT, color = Dv.label3, fontSize = 11.sp, lineHeight = 16.sp)
        Spacer(Modifier.height(16.dp))
    }
}
