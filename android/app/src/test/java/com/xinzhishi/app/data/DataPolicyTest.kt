package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataPolicyTest {
    private val sharedCover = "/data/user/0/com.xinzhishi.app/files/covers/shared-cover.jpg"
    private val otherCover = "/data/user/0/com.xinzhishi.app/files/covers/other.jpg"

    @Test
    fun sharedCoverStaysWhileAnotherPendingUndoStillReferencesIt() {
        // A 过期时 DB 引用为 0，但 B 仍在待撤销队列中引用同一封面 -> 不删
        assertFalse(CoverRetentionPolicy.shouldDeleteOrphan(0, listOf(sharedCover), sharedCover))
        // B 也过期后待撤销队列为空且 DB 无引用 -> 允许清理
        assertTrue(CoverRetentionPolicy.shouldDeleteOrphan(0, emptyList(), sharedCover))
        // DB 仍有文章引用（例如 B 已撤销恢复）-> 不删
        assertFalse(CoverRetentionPolicy.shouldDeleteOrphan(1, emptyList(), sharedCover))
        // 其他待撤销快照引用别的封面不影响删除本封面
        assertTrue(CoverRetentionPolicy.shouldDeleteOrphan(0, listOf(otherCover), sharedCover))
        // 空路径不删除
        assertFalse(CoverRetentionPolicy.shouldDeleteOrphan(0, emptyList(), null))
        assertFalse(CoverRetentionPolicy.shouldDeleteOrphan(0, emptyList(), "  "))
        // 待撤销列表里包含 null 封面项也不影响判断
        assertTrue(CoverRetentionPolicy.shouldDeleteOrphan(0, listOf(null, otherCover), sharedCover))
    }

    @Test
    fun deleteThenClearThenOldUndoIsRejectedAndCannotWriteBack() {
        val generation = ClearGenerationCounter()
        val undo = UndoManager<String>()
        // 删除文章：快照绑定清空代次 0
        val token = undo.register("旧文章快照", generation.current())
        assertEquals(0L, generation.current())

        // 清空事务成功后：代次递增为 1
        generation.onEvent(DataMutationEvent.CLEAR_SUCCEEDED)
        assertEquals(1L, generation.current())

        // 旧代次撤销：锁内策略判定 STALE，撤销管理器也拒绝返回快照 -> 不会写回数据库
        assertEquals(UndoRestoreDecision.STALE, UndoRestorePolicy.decide(0L, generation.current(), urlExists = false))
        assertNull(undo.undo(token, generation.current()))
        assertEquals(0, undo.pendingCount())

        // 清空后新删除仍可正常撤销
        val newToken = undo.register("新文章快照", generation.current())
        assertEquals(UndoRestoreDecision.RESTORE, UndoRestorePolicy.decide(generation.current(), generation.current(), urlExists = false))
        assertEquals("新文章快照", undo.undo(newToken, generation.current()))
    }

    @Test
    fun restorePolicyOrdersStaleBeforeExists() {
        assertEquals(UndoRestoreDecision.STALE, UndoRestorePolicy.decide(0L, 1L, urlExists = true))
        assertEquals(UndoRestoreDecision.EXISTS, UndoRestorePolicy.decide(1L, 1L, urlExists = true))
        assertEquals(UndoRestoreDecision.RESTORE, UndoRestorePolicy.decide(1L, 1L, urlExists = false))
    }

    @Test
    fun invalidImportDoesNotBumpClearGenerationOrCancelInflightCollection() {
        val generation = ClearGenerationCounter()
        val inflightExpected = generation.current()
        assertEquals(0L, inflightExpected)

        // 无效/损坏备份校验失败：不触发 CLEAR_SUCCEEDED，代次不变、在途收藏代次仍有效
        val bad = BackupValidator.validateImport("{ this is not json")
        assertFalse(bad.valid)
        generation.onEvent(DataMutationEvent.IMPORT_REJECTED)
        assertEquals(0L, generation.current())
        assertTrue(generation.isCurrent(inflightExpected))

        // 合法合并导入也不递增「清空代次」，不取消无关在途收藏
        val good = BackupValidator.validateImport("""{"version":2,"folders":[],"articles":[]}""")
        assertTrue(good.valid)
        generation.onEvent(DataMutationEvent.IMPORT_SUCCEEDED)
        assertEquals(0L, generation.current())
        assertTrue(generation.isCurrent(inflightExpected))

        // 只有清空事务成功事件才递增代次并取消旧在途收藏
        generation.onEvent(DataMutationEvent.CLEAR_SUCCEEDED)
        assertEquals(1L, generation.current())
        assertFalse(generation.isCurrent(inflightExpected))
    }

    @Test
    fun failedClearDoesNotBumpGenerationSoOldUndoRemainsValid() {
        // 清空事务失败时不发送 CLEAR_SUCCEEDED：代次保持不变、旧撤销仍可正常恢复
        val generation = ClearGenerationCounter()
        val undo = UndoManager<String>()
        val token = undo.register("文章", generation.current())
        assertEquals(0L, generation.current())
        assertEquals(UndoRestoreDecision.RESTORE, UndoRestorePolicy.decide(0L, generation.current(), urlExists = false))
        assertEquals("文章", undo.undo(token, generation.current()))
    }
}
