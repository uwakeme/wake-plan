package com.wakeplan.app.ui.common

import androidx.compose.ui.graphics.Color
import android.graphics.Color as AndroidColor

/**
 * 把 "#RRGGBB" 字符串解析为 Compose Color
 * 用 framework API（AndroidColor.parseColor）跨 Compose 版本稳定 —
 * Compose 1.6+ 的 Color.value 改成了 sRGB float-encoded ULong，不再是简单 ARGB Long
 * (详见 agent memory "Compose 1.6+ Color.value 已不是 ARGB Long")
 */
fun parseHexColor(hex: String): Color = Color(AndroidColor.parseColor(hex))

/**
 * 安全版：颜色非法时回退到 [fallback]，不抛异常。
 *
 * 审查修复：AndroidColor.parseColor 对非法字符串抛 IllegalArgumentException，
 * 而渲染侧只有部分位置做了保护 —— 脏数据（备份导入）会让 Today 屏直接崩。
 * 统一走这个函数，渲染层就不必各处 try/catch。
 */
fun parseHexColorOrDefault(hex: String, fallback: Color): Color =
    try {
        parseHexColor(hex)
    } catch (_: IllegalArgumentException) {
        fallback
    }
