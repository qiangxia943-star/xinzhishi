package com.xinzhishi.app.data

/**
 * 抽屉式模糊速览（Peek Drawer）索引边界纯逻辑（可 JVM 单测）：
 * - 初始/翻页索引夹取；
 * - 列表在抽屉打开期间发生变化（标已读后从未读筛选消失、移动文件夹、删除）时定位当前预览项；
 * - 顶部位置指示（如 2 / 14）。
 */
object PeekDrawerPolicy {
    fun pageCount(itemCount: Int): Int = itemCount.coerceAtLeast(0)

    fun clampIndex(index: Int, itemCount: Int): Int = when {
        itemCount <= 0 -> -1
        index < 0 -> 0
        index >= itemCount -> itemCount - 1
        else -> index
    }

    fun indexOf(ids: List<Long>, id: Long?): Int = if (id == null) -1 else ids.indexOf(id)

    /**
     * 列表变化后定位当前预览项：
     * - 新列表为空 → -1（调用方收起抽屉）；
     * - 当前项仍存在 → 返回其新位置（前一条/后一条被删除时自动跟随同一条内容）；
     * - 当前项已消失（筛选/移动/删除） → 原索引夹取到新列表边界（越界回退到最后一条）。
     */
    fun resolveIndex(oldIds: List<Long>, currentId: Long?, currentIndex: Int, newIds: List<Long>): Int {
        if (newIds.isEmpty()) return -1
        if (currentId != null) {
            val same = newIds.indexOf(currentId)
            if (same >= 0) return same
        }
        return clampIndex(currentIndex, newIds.size)
    }

    /** 顶部位置指示，如 "2 / 14"；空列表返回 "0 / 0"；越界自动夹取 */
    fun pageIndicator(pageIndex: Int, itemCount: Int): String {
        if (itemCount <= 0) return "0 / 0"
        val page = pageIndex.coerceIn(0, itemCount - 1)
        return "${page + 1} / $itemCount"
    }

    fun canSwipe(itemCount: Int): Boolean = itemCount > 1

    fun isCurrentlyVisible(ids: List<Long>, id: Long?): Boolean = id != null && ids.contains(id)
}
