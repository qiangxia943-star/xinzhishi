package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagUtilsTest {
    // 两个只在第 14 字不同的 16 字旧标签（旧实现截断到 12 字会把它们压成同一个，导致丢标签）
    private val oldA = "电化学原位阻抗分析测试方法甲标签"
    private val oldB = "电化学原位阻抗分析测试方法乙标签"

    @Test
    fun sixteenCharDualOldTagsPreservedWhenOnlyEditingSummary() {
        assertEquals(16, oldA.length)
        assertEquals(16, oldB.length)
        assertEquals(oldA.take(12), oldB.take(12)) // 旧截断逻辑确实会碰撞
        val existing = listOf(oldA, oldB)

        val result = TagUtils.prepareSave(existing, "")

        assertNull(result.error)
        assertFalse(result.added)
        assertEquals(existing, result.tags)
        assertEquals(listOf(oldA, oldB), result.tags)
    }

    @Test
    fun pendingTagInInputIsCommittedOnSaveWithoutTouchingOldTags() {
        val existing = listOf(oldA, oldB)

        val result = TagUtils.prepareSave(existing, "  #Review  ")

        assertNull(result.error)
        assertTrue(result.added)
        assertEquals(listOf(oldA, oldB, "Review"), result.tags)
        assertEquals(oldA, result.tags[0])
        assertEquals(oldB, result.tags[1])
    }

    @Test
    fun pendingTagAlreadyExistsIsIgnoredAndInvalidPendingBlocksWithError() {
        val existing = listOf("AI", oldA)

        val dup = TagUtils.prepareSave(existing, "ai")
        assertNull(dup.error)
        assertFalse(dup.added)
        assertEquals(existing, dup.tags)

        val tooLong = TagUtils.prepareSave(existing, "一二三四五六七八九十十一十二十三十四十五十六十七")
        assertNotNull(tooLong.error)
        assertEquals(existing, tooLong.tags)

        val full = (1..TagUtils.MAX_TAGS).map { "t$it" }
        val over = TagUtils.prepareSave(full, "extra")
        assertNotNull(over.error)
        assertEquals(full, over.tags)
    }

    @Test
    fun addTagValidatesNewTagsAndKeepsOldValues() {
        val existing = listOf(oldA, oldB)

        val added = TagUtils.addTag(existing, "  #DFT ")
        assertNull(added.error)
        assertTrue(added.added)
        assertEquals(listOf(oldA, oldB, "DFT"), added.tags)

        val empty = TagUtils.addTag(existing, "   ")
        assertNull(empty.error)
        assertFalse(empty.added)
        assertEquals(existing, empty.tags)

        val tooLong = TagUtils.addTag(existing, "一二三四五六七八九十十一十二十三十四十五十六十七")
        assertNotNull(tooLong.error)
        assertEquals(existing, tooLong.tags)

        val dup = TagUtils.addTag(existing, oldA)
        assertNotNull(dup.error)
        assertEquals(existing, dup.tags)

        val full = (1..TagUtils.MAX_TAGS).map { "t$it" }
        val over = TagUtils.addTag(full, "extra")
        assertNotNull(over.error)
        assertEquals(full, over.tags)
    }

    @Test
    fun removeTagRemovesOnlyExactMatch() {
        assertEquals(listOf(oldA), TagUtils.removeTag(listOf(oldA, oldB), oldB))
    }
}
