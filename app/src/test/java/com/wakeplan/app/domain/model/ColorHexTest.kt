package com.wakeplan.app.domain.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * ColorHex —— 审查修复新增的计划颜色校验
 *
 * 背景：颜色值此前无任何写入校验，而渲染侧只有部分位置做了 runCatching 保护，
 * 脏备份导入后 parseHexColor 会在 Today 屏抛异常直接崩掉。
 */
@DisplayName("ColorHex")
class ColorHexTest {

    @Test
    fun `合法 hex 通过校验`() {
        assertTrue(ColorHex.isValid("#C48520"))
        assertTrue(ColorHex.isValid("#c48520"))
        assertTrue(ColorHex.isValid("  #C48520  "))
    }

    @Test
    fun `非法 hex 不通过校验`() {
        assertFalse(ColorHex.isValid(""))
        assertFalse(ColorHex.isValid("C48520"))      // 缺 #
        assertFalse(ColorHex.isValid("#C4852"))      // 位数不足
        assertFalse(ColorHex.isValid("#C485200"))    // 位数超了
        assertFalse(ColorHex.isValid("#GGGGGG"))     // 非 hex 字符
        assertFalse(ColorHex.isValid("not-a-color"))
    }

    @Test
    fun `合法值规范化成大写`() {
        assertEquals("#C48520", ColorHex.normalize("#c48520"))
        assertEquals("#C48520", ColorHex.normalize("  #C48520 "))
    }

    @Test
    fun `非法值回退到兜底色`() {
        assertEquals(ColorHex.DEFAULT, ColorHex.normalize("not-a-color"))
        assertEquals("#123456", ColorHex.normalize("", fallback = "#123456"))
    }
}
