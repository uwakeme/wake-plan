package com.wakeplan.app.domain.model

/**
 * 计划颜色（"#RRGGBB"）的校验与规范化。
 *
 * 审查修复：此前颜色值从 UI / 备份导入到实体全程透传，无任何格式校验，
 * 而渲染侧只有部分位置做了 runCatching 保护 —— 脏备份导入后
 * parseHexColor 会在 Today 屏抛 IllegalArgumentException 直接崩掉。
 *
 * 放在 domain 层：data 与 ui 都要用，ui 不能被 data 依赖。
 */
object ColorHex {

    /** 兜底色（与主题 primary 同色） */
    const val DEFAULT = "#F0B44A"

    private val PATTERN = Regex("^#[0-9A-Fa-f]{6}$")

    /** 是否是合法的 "#RRGGBB" */
    fun isValid(hex: String): Boolean = PATTERN.matches(hex.trim())

    /**
     * 合法 → 去空格并统一大写；非法 → 返回 [fallback]。
     * 写入路径统一走这里，保证库里不会存进渲染不出来的颜色。
     */
    fun normalize(hex: String, fallback: String = DEFAULT): String {
        val trimmed = hex.trim()
        return if (isValid(trimmed)) trimmed.uppercase() else fallback
    }
}
