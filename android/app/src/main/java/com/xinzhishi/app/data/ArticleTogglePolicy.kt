package com.xinzhishi.app.data

/** 已读切换后的状态（含 read_at 同步规则） */
data class ReadToggleState(
    val isRead: Boolean,
    val readAt: Long?,
)

/**
 * 标星/已读原子翻转（纯逻辑 + SQL 常量，可 JVM 单测）：
 * 使用单条 UPDATE ... SET col = 1 - col 原子翻转，避免「先读后写」在快速双击/并发点击时
 * 两次切换读到同一旧值而丢失一次翻转。UI 侧通过 Repository 在串行锁内执行该原子 SQL 并回读最终状态。
 */
object ArticleTogglePolicy {
    /** 原子翻转星标：单条 UPDATE，无需先 SELECT */
    const val SQL_FLIP_STAR = "UPDATE articles SET is_starred = 1 - is_starred WHERE id = ?"

    /** 原子翻转已读并同步 read_at：旧 is_read=0 → 1 且 write now；旧 is_read=1 → 0 且置 NULL */
    const val SQL_FLIP_READ =
        "UPDATE articles SET is_read = 1 - is_read, read_at = CASE WHEN is_read = 0 THEN ? ELSE NULL END WHERE id = ?"

    fun flipStarred(current: Boolean): Boolean = !current

    fun flipRead(current: ReadToggleState, now: Long): ReadToggleState =
        if (current.isRead) {
            ReadToggleState(isRead = false, readAt = null)
        } else {
            ReadToggleState(isRead = true, readAt = now.coerceAtLeast(0L))
        }

    fun finalStarredAfterFlips(initial: Boolean, flips: Int): Boolean {
        val n = flips.coerceAtLeast(0)
        return if (n % 2 == 0) initial else !initial
    }

    fun finalReadAfterFlips(initial: ReadToggleState, flips: Int, now: Long): ReadToggleState {
        var state = initial
        repeat(flips.coerceAtLeast(0)) { state = flipRead(state, now) }
        return state
    }
}
