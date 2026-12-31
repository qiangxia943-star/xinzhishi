package com.xinzhishi.app.data

/**
 * 左滑动作区尺寸（dp）：v3.2.0 起横条与卡片统一为横向 3 按钮动作区。
 * 每按钮 60dp 宽 x 60dp 高（>= 48dp 触控热区），间距 4dp，左右内边距共 8dp，总宽 196dp。
 */
object SwipeActionLayout {
    const val LIST_ACTION_WIDTH_DP = 196f
    const val CARD_ACTION_WIDTH_DP = 196f

    fun widthDp(mode: LibraryViewMode): Float = when (mode) {
        LibraryViewMode.LIST -> LIST_ACTION_WIDTH_DP
        LibraryViewMode.CARD -> CARD_ACTION_WIDTH_DP
    }
}

/**
 * 左滑行高策略（纯逻辑，可 JVM 单测）：
 * - v3.2.0 起固定 68dp 行高（Sizes.listRowHeight），左滑展开不再改变行高，彻底移除布局高度动画；
 * - 横条与卡片均使用横向 3 按钮动作区，按钮 60x60dp、间距 4dp、两侧各 4dp 内边距，总宽 196dp。
 */
object SwipeRowExpandPolicy {
    const val ROW_HEIGHT_DP = 68
    const val COLLAPSED_HEIGHT_DP = 68
    const val EXPANDED_HEIGHT_DP = 68
    const val ACTION_BUTTON_WIDTH_DP = 60
    const val ACTION_BUTTON_HEIGHT_DP = 60
    const val ACTION_VERTICAL_PADDING_DP = 4
    const val ACTION_HORIZONTAL_PADDING_DP = 4
    const val ACTION_GAP_DP = 4
    const val ACTION_COUNT = 3
    const val EXPAND_DURATION_MS = 0

    fun rowHeightDp(mode: LibraryViewMode, actionsVisible: Boolean): Int = ROW_HEIGHT_DP

    fun actionRowWidthDp(): Float =
        (ACTION_BUTTON_WIDTH_DP * ACTION_COUNT +
            ACTION_GAP_DP * (ACTION_COUNT - 1) +
            ACTION_HORIZONTAL_PADDING_DP * 2).toFloat()
}

/**
 * 左滑松手/取消后的吸附决策（纯函数，可 JVM 单测）：
 * - 位置阈值：拖动超过动作区宽度 35% → 展开，否则收起；
 * - 速度阈值：300dp/s；快速右滑（+速度）一律收起、快速左滑（-速度）一律展开；
 * - 手势取消（cancelled=true）不采纳速度，只按位置判定；
 * - 目标只可能是 0（完全收起）或 -actionWidthDp（完全展开），绝不返回中间值。
 */
object SwipeSettlePolicy {
    const val POSITION_THRESHOLD_FRACTION = 0.35f
    const val VELOCITY_THRESHOLD_DP_PER_SEC = 300f

    data class Decision(val open: Boolean, val snapOffsetDp: Float)

    fun decide(
        offsetDp: Float,
        actionWidthDp: Float,
        velocityDpPerSec: Float,
        cancelled: Boolean = false,
    ): Decision {
        if (actionWidthDp <= 0f) return Decision(open = false, snapOffsetDp = 0f)
        val clamped = offsetDp.coerceIn(-actionWidthDp, 0f)
        val threshold = actionWidthDp * POSITION_THRESHOLD_FRACTION
        val positionOpen = clamped <= -threshold
        val velocityOpen: Boolean? = when {
            cancelled -> null
            velocityDpPerSec <= -VELOCITY_THRESHOLD_DP_PER_SEC -> true
            velocityDpPerSec >= VELOCITY_THRESHOLD_DP_PER_SEC -> false
            else -> null
        }
        val open = velocityOpen ?: positionOpen
        return Decision(open = open, snapOffsetDp = if (open) -actionWidthDp else 0f)
    }
}
