package com.xinzhishi.app.data

/**
 * 按唯一 token 绑定删除快照与清空代次：连续删除时每个快照独立保存，互不覆盖；
 * 撤销时仅在代次一致时取出快照（清空后旧代次快照一律失效），过期清理按 token 取出。
 */
class UndoManager<T> {
    private data class Entry<T>(val snapshot: T, val generation: Long)

    private val entries = LinkedHashMap<Long, Entry<T>>()
    private var seq = 0L

    @Synchronized
    fun register(snapshot: T, generation: Long = 0L): Long {
        seq += 1
        val token = seq
        entries[token] = Entry(snapshot, generation)
        return token
    }

    /**
     * 执行撤销：仅在记录代次与当前代次一致时取出并返回快照；
     * 代次不一致（例如清空后）会移除该失效记录并返回 null。
     */
    @Synchronized
    fun undo(token: Long, currentGeneration: Long = 0L): T? {
        val entry = entries.remove(token) ?: return null
        return if (entry.generation == currentGeneration) entry.snapshot else null
    }

    /** 取出并移除对应快照，供调用方清理孤立资源（不校验代次） */
    @Synchronized
    fun expire(token: Long): T? = entries.remove(token)?.snapshot

    @Synchronized
    fun remove(token: Long): T? = entries.remove(token)?.snapshot

    @Synchronized
    fun peek(token: Long): T? = entries[token]?.snapshot

    @Synchronized
    fun peekWithGeneration(token: Long): Pair<T, Long>? {
        val entry = entries[token] ?: return null
        return entry.snapshot to entry.generation
    }

    @Synchronized
    fun pending(): List<T> = entries.values.map { it.snapshot }

    @Synchronized
    fun anyPending(predicate: (T) -> Boolean): Boolean = entries.values.any { predicate(it.snapshot) }

    @Synchronized
    fun pendingCount(): Int = entries.size

    @Synchronized
    fun clear(): List<T> {
        val all = entries.values.map { it.snapshot }
        entries.clear()
        return all
    }
}
