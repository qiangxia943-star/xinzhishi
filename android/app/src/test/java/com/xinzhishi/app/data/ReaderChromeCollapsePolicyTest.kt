package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderChromeCollapsePolicyTest {
    @Test
    fun collapsesWhenScrollingDownPastThreshold() {
        val p = ReaderChromeCollapsePolicy()
        assertFalse(p.isCollapsed)
        // 顶部附近小幅上滑不收（短文章 / 顶部抖动）
        assertNull(p.onScroll(30, 20, 1_000L))
        assertNull(p.onScroll(36, 30, 1_010L))
        assertFalse(p.isCollapsed)
        // 手指上滑（scrollY 增大）且离开顶部超过阈值 → 收起
        assertEquals(true, p.onScroll(40, 36, 1_020L))
        assertTrue(p.isCollapsed)
    }

    @Test
    fun doesNotCollapseOnDownwardScrollOrZeroDelta() {
        val p = ReaderChromeCollapsePolicy()
        assertNull(p.onScroll(100, 120, 1_000L))
        assertNull(p.onScroll(100, 100, 1_010L))
        assertFalse(p.isCollapsed)
    }

    @Test
    fun ignoresScrollEventsDuringAnimationGuard() {
        val p = ReaderChromeCollapsePolicy()
        assertEquals(true, p.onScroll(120, 100, 1_000L))
        // 折叠动画期间 WebView 视口变高可能触发滚动回调/钳制：保护期内忽略，避免展开抖动
        assertNull(p.onScroll(20, 120, 1_100L))
        assertNull(p.onScroll(4, 20, 1_300L))
        assertTrue(p.isCollapsed)
        // 保护期（420ms）结束后才按真实滚动处理
        assertEquals(false, p.onScroll(3, 4, 1_500L))
        assertFalse(p.isCollapsed)
    }

    @Test
    fun expandsAfterAccumulatedDownwardScroll() {
        val p = ReaderChromeCollapsePolicy()
        assertEquals(true, p.onScroll(200, 180, 1_000L))
        // 单次小幅下滑累计不足 14px 不恢复，累计到阈值才恢复
        assertNull(p.onScroll(194, 200, 1_500L)) // 累计 6
        assertNull(p.onScroll(188, 194, 1_510L)) // 累计 12
        assertEquals(false, p.onScroll(180, 188, 1_520L)) // 累计 20 >= 14
        assertFalse(p.isCollapsed)
    }

    @Test
    fun upwardScrollResetsReverseAccumulation() {
        val p = ReaderChromeCollapsePolicy()
        assertEquals(true, p.onScroll(200, 180, 1_000L))
        assertNull(p.onScroll(192, 200, 1_500L)) // 累计 8
        assertNull(p.onScroll(210, 192, 1_510L)) // 反向：清零
        assertNull(p.onScroll(204, 210, 1_520L)) // 累计 6
        assertNull(p.onScroll(198, 204, 1_530L)) // 累计 12
        assertEquals(false, p.onScroll(193, 198, 1_540L)) // 累计 17 >= 14 → 恢复
        assertFalse(p.isCollapsed)
    }

    @Test
    fun restoresWhenBackToTopEvenWithSmallStep() {
        val p = ReaderChromeCollapsePolicy()
        assertEquals(true, p.onScroll(120, 100, 1_000L))
        // 回到顶部 4px 以内，即使单次下滑距离不足也立即恢复
        assertEquals(false, p.onScroll(2, 6, 1_500L))
        assertFalse(p.isCollapsed)
    }

    @Test
    fun guardAlsoPreventsImmediateRecollapseAfterExpand() {
        val p = ReaderChromeCollapsePolicy()
        assertEquals(true, p.onScroll(120, 100, 1_000L))
        assertEquals(false, p.onScroll(4, 20, 1_500L))
        assertNull(p.onScroll(80, 4, 1_600L)) // 保护期内忽略
        assertFalse(p.isCollapsed)
        assertEquals(true, p.onScroll(90, 80, 2_000L))
        assertTrue(p.isCollapsed)
    }

    @Test
    fun resetExpandsAndClearsGuard() {
        val p = ReaderChromeCollapsePolicy()
        assertEquals(true, p.onScroll(120, 100, 1_000L))
        assertTrue(p.isCollapsed)
        assertTrue(p.reset())
        assertFalse(p.isCollapsed)
        // 复位后不受旧保护期影响，可立即按新滚动收起
        assertEquals(true, p.onScroll(120, 100, 1_010L))
        // 已展开时 reset 返回 false
        p.reset()
        assertFalse(p.reset())
    }

    @Test
    fun staysCollapsedWhileScrollingFurtherDown() {
        val p = ReaderChromeCollapsePolicy()
        assertEquals(true, p.onScroll(120, 100, 1_000L))
        assertNull(p.onScroll(300, 120, 1_500L))
        assertNull(p.onScroll(600, 300, 1_600L))
        assertTrue(p.isCollapsed)
    }
}
