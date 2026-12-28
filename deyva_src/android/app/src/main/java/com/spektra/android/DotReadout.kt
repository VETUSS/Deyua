package com.spektra.android

import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * 点阵读数 v4：全 App 滑条/参数行右侧橙色读数的统一渲染。
 *
 * 字符 → 资源键映射，43 件/主题共 86 张 PNG（@6x 透明底，28dp 高）：
 * 数字/正负号/小数点/×/°、21 个拉丁大小写字母、7 个中文状态字；
 * 空格推进 6dp，左右各 12dp 留白，瞬时换字、语义仍读原文。
 * 映射表外字符不静默用设备字体混排：debug 记录日志并整串临时保留原 Mono 兜底。
 */
@Composable
fun DotReadout(text: String, modifier: Modifier = Modifier) {
    val night = DvTheme.night.value
    val keys = text.map { readoutKey(it) }
    if (keys.any { it == UNMAPPED }) {
        Log.d("DotReadout", "unmapped char in readout: $text")
        Mono(text, color = if (night) Color(0xFFFFB25E) else Color(0xFFC05820),
            size = 22f, weight = FontWeight.SemiBold,
            modifier = modifier.wrapContentWidth(Alignment.End))
        return
    }
    Row(
        modifier.wrapContentWidth(Alignment.End).semantics { contentDescription = text },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(12.dp))
        keys.forEach { key ->
            if (key == null) {
                Spacer(Modifier.width(6.dp))
            } else {
                val adv = when {
                    key == "dot" -> 8
                    key == "deg" -> 9
                    key.startsWith("cn_") -> 24
                    else -> 14
                }
                val res = readoutRes(key, night)
                if (res != 0) {
                    Image(painterResource(res), contentDescription = null,
                        modifier = Modifier.size(adv.dp, 28.dp),
                        contentScale = ContentScale.FillBounds)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
    }
}

private const val UNMAPPED = "\u0000UNMAPPED"

private fun readoutKey(ch: Char): String? = when (ch) {
    in '0'..'9' -> ch.toString()
    '+' -> "plus"
    '-' -> "minus"
    '.' -> "dot"
    '×' -> "times"
    '°' -> "deg"
    ' ' -> null
    '关' -> "cn_off"
    '开' -> "cn_on"
    '低' -> "cn_low"
    '高' -> "cn_high"
    '随' -> "cn_sui"
    '机' -> "cn_ji"
    '档' -> "cn_dang"
    else -> if (ch.isLetter()) "lat_${ch.lowercaseChar()}_${if (ch.isUpperCase()) "u" else "l"}"
            else UNMAPPED
}

private fun readoutRes(key: String, night: Boolean): Int = when (key) {
    "0" -> if (night) R.drawable.skin_readout_0_night else R.drawable.skin_readout_0_day
    "1" -> if (night) R.drawable.skin_readout_1_night else R.drawable.skin_readout_1_day
    "2" -> if (night) R.drawable.skin_readout_2_night else R.drawable.skin_readout_2_day
    "3" -> if (night) R.drawable.skin_readout_3_night else R.drawable.skin_readout_3_day
    "4" -> if (night) R.drawable.skin_readout_4_night else R.drawable.skin_readout_4_day
    "5" -> if (night) R.drawable.skin_readout_5_night else R.drawable.skin_readout_5_day
    "6" -> if (night) R.drawable.skin_readout_6_night else R.drawable.skin_readout_6_day
    "7" -> if (night) R.drawable.skin_readout_7_night else R.drawable.skin_readout_7_day
    "8" -> if (night) R.drawable.skin_readout_8_night else R.drawable.skin_readout_8_day
    "9" -> if (night) R.drawable.skin_readout_9_night else R.drawable.skin_readout_9_day
    "plus" -> if (night) R.drawable.skin_readout_plus_night else R.drawable.skin_readout_plus_day
    "minus" -> if (night) R.drawable.skin_readout_minus_night else R.drawable.skin_readout_minus_day
    "dot" -> if (night) R.drawable.skin_readout_dot_night else R.drawable.skin_readout_dot_day
    "times" -> if (night) R.drawable.skin_readout_times_night else R.drawable.skin_readout_times_day
    "deg" -> if (night) R.drawable.skin_readout_deg_night else R.drawable.skin_readout_deg_day
    "cn_off" -> if (night) R.drawable.skin_readout_cn_off_night else R.drawable.skin_readout_cn_off_day
    "cn_on" -> if (night) R.drawable.skin_readout_cn_on_night else R.drawable.skin_readout_cn_on_day
    "cn_low" -> if (night) R.drawable.skin_readout_cn_low_night else R.drawable.skin_readout_cn_low_day
    "cn_high" -> if (night) R.drawable.skin_readout_cn_high_night else R.drawable.skin_readout_cn_high_day
    "cn_sui" -> if (night) R.drawable.skin_readout_cn_sui_night else R.drawable.skin_readout_cn_sui_day
    "cn_ji" -> if (night) R.drawable.skin_readout_cn_ji_night else R.drawable.skin_readout_cn_ji_day
    "cn_dang" -> if (night) R.drawable.skin_readout_cn_dang_night else R.drawable.skin_readout_cn_dang_day
    "lat_a_u" -> if (night) R.drawable.skin_readout_lat_a_u_night else R.drawable.skin_readout_lat_a_u_day
    "lat_b_u" -> if (night) R.drawable.skin_readout_lat_b_u_night else R.drawable.skin_readout_lat_b_u_day
    "lat_c_u" -> if (night) R.drawable.skin_readout_lat_c_u_night else R.drawable.skin_readout_lat_c_u_day
    "lat_e_u" -> if (night) R.drawable.skin_readout_lat_e_u_night else R.drawable.skin_readout_lat_e_u_day
    "lat_g_u" -> if (night) R.drawable.skin_readout_lat_g_u_night else R.drawable.skin_readout_lat_g_u_day
    "lat_i_u" -> if (night) R.drawable.skin_readout_lat_i_u_night else R.drawable.skin_readout_lat_i_u_day
    "lat_k_u" -> if (night) R.drawable.skin_readout_lat_k_u_night else R.drawable.skin_readout_lat_k_u_day
    "lat_p_u" -> if (night) R.drawable.skin_readout_lat_p_u_night else R.drawable.skin_readout_lat_p_u_day
    "lat_r_u" -> if (night) R.drawable.skin_readout_lat_r_u_night else R.drawable.skin_readout_lat_r_u_day
    "lat_s_u" -> if (night) R.drawable.skin_readout_lat_s_u_night else R.drawable.skin_readout_lat_s_u_day
    "lat_v_u" -> if (night) R.drawable.skin_readout_lat_v_u_night else R.drawable.skin_readout_lat_v_u_day
    "lat_a_l" -> if (night) R.drawable.skin_readout_lat_a_l_night else R.drawable.skin_readout_lat_a_l_day
    "lat_e_l" -> if (night) R.drawable.skin_readout_lat_e_l_night else R.drawable.skin_readout_lat_e_l_day
    "lat_i_l" -> if (night) R.drawable.skin_readout_lat_i_l_night else R.drawable.skin_readout_lat_i_l_day
    "lat_l_l" -> if (night) R.drawable.skin_readout_lat_l_l_night else R.drawable.skin_readout_lat_l_l_day
    "lat_m_l" -> if (night) R.drawable.skin_readout_lat_m_l_night else R.drawable.skin_readout_lat_m_l_day
    "lat_o_l" -> if (night) R.drawable.skin_readout_lat_o_l_night else R.drawable.skin_readout_lat_o_l_day
    "lat_p_l" -> if (night) R.drawable.skin_readout_lat_p_l_night else R.drawable.skin_readout_lat_p_l_day
    "lat_r_l" -> if (night) R.drawable.skin_readout_lat_r_l_night else R.drawable.skin_readout_lat_r_l_day
    "lat_s_l" -> if (night) R.drawable.skin_readout_lat_s_l_night else R.drawable.skin_readout_lat_s_l_day
    "lat_v_l" -> if (night) R.drawable.skin_readout_lat_v_l_night else R.drawable.skin_readout_lat_v_l_day
    else -> 0
}
