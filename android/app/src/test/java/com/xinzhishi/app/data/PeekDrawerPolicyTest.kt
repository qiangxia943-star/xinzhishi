package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PeekDrawerPolicyTest {
    @Test
    fun clampsInitialAndPageIndexesForBoundaryCases() {
        assertEquals(0, PeekDrawerPolicy.clampIndex(-1, 5))
        assertEquals(0, PeekDrawerPolicy.clampIndex(-99, 5))
        assertEquals(0, PeekDrawerPolicy.clampIndex(0, 5))
        assertEquals(4, PeekDrawerPolicy.clampIndex(4, 5))
        assertEquals(4, PeekDrawerPolicy.clampIndex(5, 5))
        assertEquals(4, PeekDrawerPolicy.clampIndex(99, 5))
        // 空列表一律 -1（调用方收起抽屉，避免越界崩溃）
        assertEquals(-1, PeekDrawerPolicy.clampIndex(0, 0))
        assertEquals(-1, PeekDrawerPolicy.clampIndex(3, 0))
        assertEquals(-1, PeekDrawerPolicy.clampIndex(-2, 0))
        assertEquals(0, PeekDrawerPolicy.pageCount(-3))
        assertEquals(14, PeekDrawerPolicy.pageCount(14))
    }

    @Test
    fun pageIndicatorFormatsTwoOfFourteenAndGuardsBounds() {
        assertEquals("1 / 14", PeekDrawerPolicy.pageIndicator(0, 14))
        assertEquals("2 / 14", PeekDrawerPolicy.pageIndicator(1, 14))
        assertEquals("14 / 14", PeekDrawerPolicy.pageIndicator(13, 14))
        // 越界夹取到合法范围
        assertEquals("14 / 14", PeekDrawerPolicy.pageIndicator(99, 14))
        assertEquals("1 / 14", PeekDrawerPolicy.pageIndicator(-5, 14))
        assertEquals("1 / 1", PeekDrawerPolicy.pageIndicator(0, 1))
        assertEquals("0 / 0", PeekDrawerPolicy.pageIndicator(0, 0))
        assertEquals("0 / 0", PeekDrawerPolicy.pageIndicator(3, 0))
        assertEquals("0 / 0", PeekDrawerPolicy.pageIndicator(-1, -4))
    }

    @Test
    fun resolveIndexFollowsCurrentArticleWhenNeighborsChange() {
        val old = listOf(11L, 12L, 13L, 14L)
        // 当前项仍在：中间项被删除，索引跟随当前项前移
        assertEquals(1, PeekDrawerPolicy.resolveIndex(old, currentId = 13L, currentIndex = 2, newIds = listOf(11L, 13L, 14L)))
        // 前面的条目被删除：当前项索引从 1 变为 0
        assertEquals(0, PeekDrawerPolicy.resolveIndex(old, currentId = 12L, currentIndex = 1, newIds = listOf(12L, 13L, 14L)))
        // 列表头部插入/恢复新条目：当前项索引后移
        assertEquals(3, PeekDrawerPolicy.resolveIndex(listOf(12L, 13L), currentId = 13L, currentIndex = 1, newIds = listOf(11L, 15L, 12L, 13L)))
        // 列表重排但当前项仍在：按 id 找到新位置
        assertEquals(0, PeekDrawerPolicy.resolveIndex(old, currentId = 14L, currentIndex = 3, newIds = listOf(14L, 12L, 11L)))
    }

    @Test
    fun resolveIndexClampsOrReturnsMinusOneWhenCurrentArticleDisappears() {
        val old = listOf(11L, 12L, 13L)
        // 当前项消失（例如未读筛选下标记已读/移动文件夹/删除）：停留在原索引的下一条
        assertEquals(1, PeekDrawerPolicy.resolveIndex(old, currentId = 12L, currentIndex = 1, newIds = listOf(11L, 13L)))
        // 当前项是第一条且消失：夹取到新列表第一条
        assertEquals(0, PeekDrawerPolicy.resolveIndex(old, currentId = 11L, currentIndex = 0, newIds = listOf(12L, 13L)))
        // 当前项是最后一条且消失：越界回退到新列表最后一条
        assertEquals(1, PeekDrawerPolicy.resolveIndex(old, currentId = 13L, currentIndex = 2, newIds = listOf(11L, 12L)))
        // 当前项缺失 id：夹取越界索引
        assertEquals(1, PeekDrawerPolicy.resolveIndex(old, currentId = 999L, currentIndex = 8, newIds = listOf(11L, 12L)))
        // 列表清空：返回 -1 让抽屉自动收起
        assertEquals(-1, PeekDrawerPolicy.resolveIndex(old, currentId = 12L, currentIndex = 1, newIds = emptyList()))
        assertEquals(-1, PeekDrawerPolicy.resolveIndex(emptyList(), currentId = null, currentIndex = 0, newIds = emptyList()))
        // 单条变单条
        assertEquals(0, PeekDrawerPolicy.resolveIndex(listOf(1L), currentId = 1L, currentIndex = 0, newIds = listOf(1L)))
    }

    @Test
    fun lookupAndSwipeHelpersHandleEmptyAndNull() {
        val ids = listOf(5L, 6L, 7L)
        assertEquals(0, PeekDrawerPolicy.indexOf(ids, 5L))
        assertEquals(2, PeekDrawerPolicy.indexOf(ids, 7L))
        assertEquals(-1, PeekDrawerPolicy.indexOf(ids, 99L))
        assertEquals(-1, PeekDrawerPolicy.indexOf(ids, null))
        assertEquals(-1, PeekDrawerPolicy.indexOf(emptyList(), 5L))
        assertFalse(PeekDrawerPolicy.canSwipe(0))
        assertFalse(PeekDrawerPolicy.canSwipe(1))
        assertTrue(PeekDrawerPolicy.canSwipe(2))
        assertTrue(PeekDrawerPolicy.isCurrentlyVisible(ids, 6L))
        assertFalse(PeekDrawerPolicy.isCurrentlyVisible(ids, 4L))
        assertFalse(PeekDrawerPolicy.isCurrentlyVisible(ids, null))
        assertFalse(PeekDrawerPolicy.isCurrentlyVisible(emptyList(), 5L))
    }
}
