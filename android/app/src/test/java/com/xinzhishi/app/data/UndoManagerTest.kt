package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UndoManagerTest {
    private data class Snapshot(val title: String)

    @Test
    fun consecutiveDeletesEachGetUniqueTokenAndAreNotOverwritten() {
        val manager = UndoManager<Snapshot>()
        val t1 = manager.register(Snapshot("第一篇"))
        val t2 = manager.register(Snapshot("第二篇"))
        val t3 = manager.register(Snapshot("第三篇"))

        assertNotEquals(t1, t2)
        assertNotEquals(t2, t3)
        assertEquals(3, manager.pendingCount())

        // 按 token 撤销：拿到的是对应那一篇，不会恢复错篇
        assertEquals(Snapshot("第二篇"), manager.undo(t2))
        assertNull(manager.undo(t2)) // 同一 token 不能撤销两次
        assertEquals(2, manager.pendingCount())
        assertEquals(Snapshot("第一篇"), manager.undo(t1))
        assertEquals(Snapshot("第三篇"), manager.expire(t3))
        assertNull(manager.expire(t3))
        assertEquals(0, manager.pendingCount())
    }

    @Test
    fun expireRemovesOnlyThatSnapshotAndLeavesOthersUndoable() {
        val manager = UndoManager<Snapshot>()
        val t1 = manager.register(Snapshot("A"))
        val t2 = manager.register(Snapshot("B"))

        assertEquals(Snapshot("A"), manager.expire(t1))
        assertNull(manager.undo(t1))
        assertEquals(1, manager.pendingCount())
        assertEquals(Snapshot("B"), manager.undo(t2))
        assertEquals(0, manager.pendingCount())
    }

    @Test
    fun generationMismatchRejectsOldUndoAndRemovesStaleEntry() {
        val manager = UndoManager<Snapshot>()
        val oldToken = manager.register(Snapshot("清空前"), generation = 0L)

        // 清空代次递增为 1：旧代次快照立即失效，即使未被清空队列也会被拒绝
        assertNull(manager.undo(oldToken, currentGeneration = 1L))
        assertEquals(0, manager.pendingCount())
        assertNull(manager.peek(oldToken))

        // 新代次登记与撤销正常
        val newToken = manager.register(Snapshot("清空后"), generation = 1L)
        assertEquals(Snapshot("清空后"), manager.undo(newToken, currentGeneration = 1L))
    }

    @Test
    fun peekDoesNotConsumePendingAndClearReturnsAll() {
        val manager = UndoManager<Snapshot>()
        val t1 = manager.register(Snapshot("A"), generation = 2L)
        assertEquals(Snapshot("A"), manager.peek(t1))
        assertEquals(Snapshot("A"), manager.peekWithGeneration(t1)?.first)
        assertEquals(2L, manager.peekWithGeneration(t1)?.second)
        assertEquals(listOf(Snapshot("A")), manager.pending())
        assertEquals(true, manager.anyPending { it.title == "A" })
        assertEquals(false, manager.anyPending { it.title == "B" })
        assertEquals(1, manager.pendingCount())
        assertEquals(listOf(Snapshot("A")), manager.clear())
        assertEquals(0, manager.pendingCount())
        assertNull(manager.undo(t1, currentGeneration = 2L))
    }
}
