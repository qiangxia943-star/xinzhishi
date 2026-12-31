package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderThemePolicyTest {
    @Test
    fun darkCssCoversBackgroundTextLinksAndMediaSafety() {
        val css = ReaderThemePolicy.DARK_CSS
        assertTrue(css.contains("html.xzs-dark"))
        assertTrue(css.contains(ReaderThemePolicy.DARK_BG))
        assertTrue(css.contains(ReaderThemePolicy.DARK_TEXT))
        assertTrue(css.contains(ReaderThemePolicy.DARK_LINK))
        assertTrue(css.contains(ReaderThemePolicy.DARK_SURFACE))
        assertTrue(css.contains(ReaderThemePolicy.DARK_BORDER))
        // 链接 / 代码块 / 表格 / 引用块可读
        assertTrue(css.contains("html.xzs-dark body a"))
        assertTrue(css.contains("html.xzs-dark body pre"))
        assertTrue(css.contains("html.xzs-dark body code"))
        assertTrue(css.contains("html.xzs-dark body table"))
        assertTrue(css.contains("html.xzs-dark body blockquote"))
        // 图片/视频/Canvas/SVG 不受滤镜与透明背景规则影响
        assertTrue(css.contains("img, html.xzs-dark body video"))
        assertTrue(css.contains("filter: none !important"))
        assertTrue(css.contains(":not(img):not(video):not(canvas):not(svg)"))
        assertFalse(css.contains("linear-gradient"))
    }

    @Test
    fun applyScriptIsIdempotentSingleLineAndTogglesClass() {
        val dark = ReaderThemePolicy.applyScript(true)
        val light = ReaderThemePolicy.applyScript(false)
        assertTrue(dark.contains("classList.add('" + ReaderThemePolicy.DARK_CLASS + "')"))
        assertTrue(dark.contains("getElementById(id)"))
        assertTrue(dark.contains("xzs-reader-dark"))
        assertFalse("dark script must stay single-line", dark.contains("\n"))
        assertTrue(light.contains("classList.remove('" + ReaderThemePolicy.DARK_CLASS + "')"))
        assertTrue(light.contains("removeChild(s)"))
        assertFalse("light script must stay single-line", light.contains("\n"))
        // CSS 中的双引号/反斜杠/换行转义
        val escaped = ReaderThemePolicy.jsStringLiteral("a\"b\\c\nd")
        assertEquals("\"a\\\"b\\\\c\\nd\"", escaped)
        assertFalse(escaped.contains("\n"))
        assertTrue(escaped.startsWith("\"") && escaped.endsWith("\""))
    }

    @Test
    fun webViewBackgroundMatchesReaderPaperTone() {
        assertEquals(0xFF0C0D10.toInt(), ReaderThemePolicy.webViewBackgroundArgb(true))
        assertEquals(0xFFF5F6F8.toInt(), ReaderThemePolicy.webViewBackgroundArgb(false))
    }
}
