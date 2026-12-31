package com.xinzhishi.app.data

/**
 * 纯 Kotlin 标签矩形（替代可变 android.graphics.RectF，避免 intersect 原地修改导致的避让失效）。
 * 相交判断不修改任何矩形对象。
 */
data class LabelBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun intersects(other: LabelBox): Boolean =
        left < other.right && right > other.left && top < other.bottom && bottom > other.top
}

/** 星图标签碰撞避让（纯逻辑，可单测） */
object StarLabelLayout {
    fun overlapsAny(placed: List<LabelBox>, candidate: LabelBox): Boolean =
        placed.any { it.intersects(candidate) }

    /**
     * 依次放置候选标签，返回被接受的标签列表；选中节点标签强制保留（即使重叠）。
     */
    fun place(
        candidates: List<Pair<String, LabelBox>>,
        forceIds: Set<String> = emptySet(),
    ): List<Pair<String, LabelBox>> {
        val placed = ArrayList<Pair<String, LabelBox>>()
        val rects = ArrayList<LabelBox>()
        for ((id, box) in candidates) {
            if (id !in forceIds && overlapsAny(rects, box)) continue
            placed.add(id to box)
            rects.add(box)
        }
        return placed
    }
}
