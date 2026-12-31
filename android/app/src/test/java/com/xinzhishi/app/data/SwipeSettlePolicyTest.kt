package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeSettlePolicyTest {
    @Test
    fun actionLayoutWidthsUnifiedAt196dp() {
        assertEquals(196f, SwipeActionLayout.widthDp(LibraryViewMode.LIST), 0.01f)
        assertEquals(196f, SwipeActionLayout.widthDp(LibraryViewMode.CARD), 0.01f)
        assertEquals(SwipeActionLayout.LIST_ACTION_WIDTH_DP, SwipeActionLayout.widthDp(LibraryViewMode.LIST), 0.01f)
        assertEquals(SwipeActionLayout.CARD_ACTION_WIDTH_DP, SwipeActionLayout.widthDp(LibraryViewMode.CARD), 0.01f)
    }

    @Test
    fun slowDragUsesPositionThresholdOnly() {
        val w = 200f
        // 慢速轻微左滑（未过 35% = 70dp）→ 完全收起 0
        val closed = SwipeSettlePolicy.decide(offsetDp = -40f, actionWidthDp = w, velocityDpPerSec = -80f)
        assertFalse(closed.open)
        assertEquals(0f, closed.snapOffsetDp, 0.001f)

        // 慢速左滑超过 35% → 完全展开 -w
        val opened = SwipeSettlePolicy.decide(offsetDp = -72f, actionWidthDp = w, velocityDpPerSec = 0f)
        assertTrue(opened.open)
        assertEquals(-w, opened.snapOffsetDp, 0.001f)

        // 已展开状态慢速右滑但仍在 35% 之外（-120dp）：仍回弹到完整展开 -w
        val stayOpen = SwipeSettlePolicy.decide(offsetDp = -120f, actionWidthDp = w, velocityDpPerSec = 100f)
        assertTrue(stayOpen.open)
        assertEquals(-w, stayOpen.snapOffsetDp, 0.001f)

        // 已展开状态慢速右滑越过收起阈值（-60dp < 70dp）：回弹到 0
        val closedSlow = SwipeSettlePolicy.decide(offsetDp = -60f, actionWidthDp = w, velocityDpPerSec = 50f)
        assertFalse(closedSlow.open)
        assertEquals(0f, closedSlow.snapOffsetDp, 0.001f)

        // 35% 边界：-70dp 恰好达到阈值 → 展开；稍小 → 收起
        assertTrue(SwipeSettlePolicy.decide(-70f, w, 0f).open)
        assertFalse(SwipeSettlePolicy.decide(-69.9f, w, 0f).open)
    }

    @Test
    fun fastRightSwipeAlwaysClosesEvenIfPositionPastThreshold() {
        // 已完全展开，快速右滑但只移动一小段（位置仍 >35% 展开区），速度 >300dp/s 必须收起
        val d1 = SwipeSettlePolicy.decide(offsetDp = -140f, actionWidthDp = 200f, velocityDpPerSec = 350f)
        assertFalse(d1.open)
        assertEquals(0f, d1.snapOffsetDp, 0.001f)

        val d2 = SwipeSettlePolicy.decide(offsetDp = -150f, actionWidthDp = 200f, velocityDpPerSec = 400f)
        assertFalse(d2.open)
        assertEquals(0f, d2.snapOffsetDp, 0.001f)

        // 刚过 300dp/s 阈值即生效；299dp/s 仍按位置判定
        assertFalse(SwipeSettlePolicy.decide(-140f, 200f, 300f).open)
        assertTrue(SwipeSettlePolicy.decide(-140f, 200f, 299f).open)
        assertFalse(SwipeSettlePolicy.decide(-30f, 200f, -299f).open)
    }

    @Test
    fun fastLeftSwipeAlwaysOpensEvenIfPositionSmall() {
        val d = SwipeSettlePolicy.decide(offsetDp = -5f, actionWidthDp = 196f, velocityDpPerSec = -350f)
        assertTrue(d.open)
        assertEquals(-196f, d.snapOffsetDp, 0.001f)
        val dCard = SwipeSettlePolicy.decide(offsetDp = -10f, actionWidthDp = 196f, velocityDpPerSec = -300f)
        assertTrue(dCard.open)
        assertEquals(-196f, dCard.snapOffsetDp, 0.001f)
    }

    @Test
    fun cancelledGestureIgnoresVelocityAndSnapsByPositionOnly() {
        // 手势中断：即使有很快的速度，也只按当前位置吸附，且必须吸附到端点
        val openByPos = SwipeSettlePolicy.decide(
            offsetDp = -140f, actionWidthDp = 200f, velocityDpPerSec = 2000f, cancelled = true,
        )
        assertTrue(openByPos.open)
        assertEquals(-200f, openByPos.snapOffsetDp, 0.001f)

        val closedByPos = SwipeSettlePolicy.decide(
            offsetDp = -20f, actionWidthDp = 200f, velocityDpPerSec = -2000f, cancelled = true,
        )
        assertFalse(closedByPos.open)
        assertEquals(0f, closedByPos.snapOffsetDp, 0.001f)
    }

    @Test
    fun decisionNeverReturnsIntermediateSnapTarget() {
        val widths = listOf(0f, 196f)
        val offsets = listOf(-500f, -196f, -140f, -100f, -70f, -68.6f, -60f, -20f, -1f, 0f, 20f)
        val velocities = listOf(-2000f, -800f, -300f, -299f, -1f, 0f, 1f, 299f, 300f, 800f, 2000f)
        for (w in widths) {
            for (offset in offsets) {
                for (v in velocities) {
                    for (cancelled in listOf(false, true)) {
                        val d = SwipeSettlePolicy.decide(offset, w, v, cancelled)
                        if (w <= 0f) {
                            assertFalse(d.open)
                            assertEquals(0f, d.snapOffsetDp, 0.001f)
                        } else {
                            assertEquals(d.open, d.snapOffsetDp < 0f)
                            assertTrue(
                                "snap must be exactly 0 or -width for w=$w offset=$offset v=$v",
                                d.snapOffsetDp == 0f || d.snapOffsetDp == -w,
                            )
                        }
                    }
                }
            }
        }
    }
}
