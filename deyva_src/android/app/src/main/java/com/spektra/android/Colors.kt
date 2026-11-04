package com.spektra.android

import androidx.compose.ui.graphics.Color

/**
 * iOS / SwiftUI 深色分组风格语义色板（对应 UIKit system 色与 Material 玻璃分层）。
 * 让界面整体向 SwiftUI 靠拢：系统强调色、层级背景、label 文本灰阶、毛玻璃半透明分层。
 */
object Ios {
    // 系统强调色：冲印品牌橙（iOS systemOrange）
    val accent = Color(0xFFFF9500)
    val orangeLight = Color(0xFFFFB74D)
    // 层级背景
    val root = Color(0xFF000000)          // systemBackground
    val panel = Color(0xFF1C1C1E)         // secondarySystemBackground（卡片/分组内）
    val panelRaised = Color(0xFF2C2C2E)   // tertiarySystemBackground（抬升）
    // 毛玻璃分层（深色 Material：半透明透出下层 + 上边缘高光 + 分隔线，表现玻璃质感）
    val glassThin = Color(0x661C1C1E)     // ultraThin
    val glassRegular = Color(0x991C1C1E)  // regular
    val glassBar = Color(0x8F1C1C1E)      // 顶部/底部工具栏（56% 不透明，透出下层形成玻璃感）
    val glassHighlight = Color(0x26FFFFFF) // 玻璃上边缘高光
    // 文本 label 灰阶
    //
    // [r13] label3 从 #6B6B6F 提到 #8A8A8E。原来的三级灰在 #1C1C1E 面板上对比度只有
    // 3.2:1（WCAG 正文门槛 4.5:1），11sp 的提示句（"片边开启时画面按片门比例装框"这类）
    // 在户外或低亮度屏上基本读不出来。改后约 5.0:1，仍在"次级"这一档的观感里，
    // 但小字能看清了。label4 只做分隔线/占位块，不承载文字，保持不动。
    val label1 = Color(0xFFFFFFFF)        // primary
    val label2 = Color(0xFFB0B0B4)        // secondary
    val label3 = Color(0xFF8A8A8E)        // tertiary（原 0xFF6B6B6F，对比度不足）
    val label4 = Color(0xFF3A3A3C)        // quarternary / 分隔
    val separator = Color(0xFF38383A)
    // 功能色（用户要求：蓝色字过于突兀，统一改为次级灰 label2）
    val blue = Color(0xFFB0B0B4)          // 原 systemBlue(0xFF0A84FF)，按用户偏好改灰
    val green = Color(0xFF30D158)
    val red = Color(0xFFFF453A)
}
