package com.wakeplan.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Wake Plan — Color Tokens
 * 映射自 `design/colors_and_type.css` 的 wp 前缀令牌
 * 不要直接用这里的常量，业务层用 MaterialTheme.colorScheme.xxx
 */

// ===== DARK =====
val WpPrimaryDark = Color(0xFFF0B44A)
val WpPrimaryHoverDark = Color(0xFFD4962E)
val WpPrimaryDarkSurface = Color(0xFF2A210F)

val WpBgDark = Color(0xFF090E1A)
val WpBgElevatedDark = Color(0xFF121A2C)
val WpBgOverlayDark = Color(0xFF0F1626)
val WpBgCardDark = Color(0xFF151E32)
val WpBgInputDark = Color(0xFF0F1626)

val WpTextPrimaryDark = Color(0xFFF0F2F8)
val WpTextSecondaryDark = Color(0xFF8492AD)
// 【审查修复】原先 #4F5E78 在背景上只有 2.94:1、卡片上 2.54:1（AA 正文要 4.5:1），
// 而它被当正文色用（底栏未选中标签、12sp 日期行、卡片计划名、时间线刻度）。
// 现在提到 5.39:1 / 4.65:1。
val WpTextTertiaryDark = Color(0xFF7A88A2)
val WpTextInverseDark = Color(0xFF090E1A)

val WpBorderDark = Color(0x148492AD)
val WpBorderStrongDark = Color(0x2E8492AD)
val WpBorderSubtleDark = Color(0x0A8492AD)

val WpSuccessDark = Color(0xFF5DB88A)
val WpErrorDark = Color(0xFFE85C5C)
val WpInfoDark = Color(0xFF4A90D9)

// 【审查修复】原先这组常量全仓库零引用，且 PlanWriting 与 WpSuccessDark 同值撞车 —— 已删
val PlanSideProjectDark = Color(0xFFCAA0F2)
