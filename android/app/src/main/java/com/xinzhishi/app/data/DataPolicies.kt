package com.xinzhishi.app.data

/** 数据变更事件：只有清空事务成功才递增清空代次；导入（合并）与无效导入不递增。 */
enum class DataMutationEvent {
    CLEAR_SUCCEEDED,
    IMPORT_SUCCEEDED,
    IMPORT_REJECTED,
}

/**
 * 清空代次计数器：用于取消旧代次的在途收藏与旧撤销快照。
 * 仅在清空事务成功后通过 CLEAR_SUCCEEDED 递增；导入与无效导入不会改变代次。
 */
class ClearGenerationCounter(initial: Long = 0L) {
    @Volatile
    private var value: Long = initial

    fun current(): Long = value

    fun isCurrent(expected: Long): Boolean = expected == value

    fun onEvent(event: DataMutationEvent) {
        if (event == DataMutationEvent.CLEAR_SUCCEEDED) {
            value += 1
        }
    }
}

/** 孤立封面清理策略：DB 引用为 0 且所有待撤销快照均未引用该封面时才允许删除。 */
object CoverRetentionPolicy {
    fun shouldDeleteOrphan(
        dbRefCount: Int,
        pendingCoverPaths: Collection<String?>,
        coverPath: String?,
    ): Boolean {
        if (coverPath.isNullOrBlank()) return false
        if (dbRefCount > 0) return false
        if (pendingCoverPaths.any { it == coverPath }) return false
        return true
    }
}

enum class UndoRestoreDecision {
    RESTORE,
    STALE,
    EXISTS,
}

/** 恢复删除快照前的锁内判定：旧代次一律拒绝（STALE），同链接已存在返回 EXISTS。 */
object UndoRestorePolicy {
    fun decide(
        recordGeneration: Long,
        currentGeneration: Long,
        urlExists: Boolean,
    ): UndoRestoreDecision = when {
        recordGeneration != currentGeneration -> UndoRestoreDecision.STALE
        urlExists -> UndoRestoreDecision.EXISTS
        else -> UndoRestoreDecision.RESTORE
    }
}

/**
 * 撤销代次门（P0-3 修复）：
 * 把“锁内读取一次当前清空代次 → 显式登记到 UndoManager → 恢复时按同一来源比对”
 * 固化为唯一入口，杜绝 register 落回默认代次 0 导致清空后新删除的文章无法撤销。
 * 所有方法都必须在仓库 mutationLock 锁内调用（或由持有该锁的仓库方法调用）。
 */
class UndoGenerationGate<T>(
    private val undoManager: UndoManager<T>,
    private val counter: ClearGenerationCounter,
) {
    /** 当前清空代次（唯一读取来源）。 */
    fun currentGeneration(): Long = counter.current()

    /** 登记撤销快照：读取一次当前代次，并显式传给 UndoManager.register（绝不使用默认 0）。 */
    fun registerLocked(snapshot: T): Long {
        val generation = counter.current()
        return undoManager.register(snapshot, generation = generation)
    }

    fun peekWithGeneration(token: Long): Pair<T, Long>? = undoManager.peekWithGeneration(token)

    fun remove(token: Long): T? = undoManager.remove(token)

    fun expire(token: Long): T? = undoManager.expire(token)

    fun pending(): List<T> = undoManager.pending()
}
