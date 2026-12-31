package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SwipeRowExpandPolicyTest {
    @Test
    fun rowHeightIsStatic68dpForBothViews() {
        assertEquals(68, SwipeRowExpandPolicy.rowHeightDp(LibraryViewMode.LIST, false))
        assertEquals(68, SwipeRowExpandPolicy.rowHeightDp(LibraryViewMode.LIST, true))
        assertEquals(68, SwipeRowExpandPolicy.rowHeightDp(LibraryViewMode.CARD, false))
        assertEquals(68, SwipeRowExpandPolicy.rowHeightDp(LibraryViewMode.CARD, true))
        assertEquals(68, SwipeRowExpandPolicy.COLLAPSED_HEIGHT_DP)
        assertEquals(68, SwipeRowExpandPolicy.EXPANDED_HEIGHT_DP)
        assertEquals(0, SwipeRowExpandPolicy.EXPAND_DURATION_MS)
    }

    @Test
    fun horizontalThreeButtonActionsAreAtLeast48dpAndSumTo196dp() {
        assertEquals(3, SwipeRowExpandPolicy.ACTION_COUNT)
        assertEquals(60, SwipeRowExpandPolicy.ACTION_BUTTON_WIDTH_DP)
        assertEquals(60, SwipeRowExpandPolicy.ACTION_BUTTON_HEIGHT_DP)
        assertEquals(true, SwipeRowExpandPolicy.ACTION_BUTTON_WIDTH_DP >= 48)
        assertEquals(true, SwipeRowExpandPolicy.ACTION_BUTTON_HEIGHT_DP >= 48)
        assertEquals(4, SwipeRowExpandPolicy.ACTION_GAP_DP)
        assertEquals(196f, SwipeRowExpandPolicy.actionRowWidthDp(), 0.001f)
        assertEquals(196f, SwipeActionLayout.widthDp(LibraryViewMode.LIST), 0.001f)
        assertEquals(196f, SwipeActionLayout.widthDp(LibraryViewMode.CARD), 0.001f)
    }
}
