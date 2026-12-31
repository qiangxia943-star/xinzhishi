package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StarLabelLayoutTest {
    @Test
    fun intersectsIsSymmetricAndDoesNotMutateInputs() {
        val a = LabelBox(0f, 0f, 10f, 10f)
        val b = LabelBox(5f, 5f, 15f, 15f)
        val c = LabelBox(20f, 20f, 30f, 30f)
        val aCopy = a.copy()
        val bCopy = b.copy()

        assertTrue(a.intersects(b))
        assertTrue(b.intersects(a))
        assertFalse(a.intersects(c))
        // 判断后原矩形对象完全未被修改（对比 android.graphics.RectF.intersect 会原地修改的问题）
        assertEquals(aCopy, a)
        assertEquals(bCopy, b)
        // 边界相接不算重叠
        assertFalse(LabelBox(0f, 0f, 10f, 10f).intersects(LabelBox(10f, 0f, 20f, 10f)))
    }

    @Test
    fun overlapsAnyDoesNotMutatePlacedRects() {
        val placed = listOf(LabelBox(0f, 0f, 20f, 10f), LabelBox(30f, 0f, 50f, 10f))
        val snapshot = placed.toList()
        val candidateOverlap = LabelBox(15f, 2f, 35f, 8f)
        val candidateFree = LabelBox(0f, 20f, 20f, 30f)
        val overlapCopy = candidateOverlap.copy()

        assertTrue(StarLabelLayout.overlapsAny(placed, candidateOverlap))
        assertFalse(StarLabelLayout.overlapsAny(placed, candidateFree))
        // 原 placed 列表与矩形、候选矩形均未被修改
        assertEquals(snapshot, placed)
        assertEquals(overlapCopy, candidateOverlap)
        assertEquals(LabelBox(0f, 0f, 20f, 10f), placed[0])
        assertEquals(LabelBox(30f, 0f, 50f, 10f), placed[1])
    }

    @Test
    fun placeSkipsOverlappingNonForcedLabelsButKeepsForcedSelected() {
        val candidates = listOf(
            "a" to LabelBox(0f, 0f, 20f, 10f),
            "b" to LabelBox(5f, 2f, 25f, 12f),   // 与 a 重叠 → 跳过
            "c" to LabelBox(40f, 0f, 60f, 10f),  // 不重叠 → 保留
            "sel" to LabelBox(10f, 5f, 30f, 15f), // 选中节点强制保留
        )
        val placed = StarLabelLayout.place(candidates, forceIds = setOf("sel"))
        assertEquals(listOf("a", "c", "sel"), placed.map { it.first })
        // 第一次放置的矩形保持原值（未被后续 intersect 污染）
        assertEquals(LabelBox(0f, 0f, 20f, 10f), placed[0].second)
        assertEquals(LabelBox(40f, 0f, 60f, 10f), placed[1].second)
        assertEquals(LabelBox(10f, 5f, 30f, 15f), placed[2].second)
        // 再次用同样输入仍得到一致结果（避让未被破坏）
        assertEquals(placed, StarLabelLayout.place(candidates, forceIds = setOf("sel")))
    }
}
