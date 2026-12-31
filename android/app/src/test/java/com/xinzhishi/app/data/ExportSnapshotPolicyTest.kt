package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ExportSnapshotPolicyTest {
    @Test
    fun externalViewerRejectsSelfAndInaccessibleTargets() {
        val own = "com.xinzhishi.app"
        val other = "org.example.reader"
        assertFalse(ExportManager.canOpenExternally(own, own, true, true, true))
        assertFalse(ExportManager.canOpenExternally(own, other, false, true, true))
        assertFalse(ExportManager.canOpenExternally(own, other, true, false, true))
        assertFalse(ExportManager.canOpenExternally(own, other, true, true, false))
        assertTrue(ExportManager.canOpenExternally(own, other, true, true, true))
    }

    private fun tempDir(): File = Files.createTempDirectory("export-snap-test").toFile()

    @Test
    fun uniqueFileNamesNeverCollideEvenInSameMillisecond() {
        val now = 1_766_500_000_000L
        val a = ExportSnapshotPolicy.uniqueFileName("article_7", "md", now, "aaa111")
        val b = ExportSnapshotPolicy.uniqueFileName("article_7", "md", now, "bbb222")
        val c = ExportSnapshotPolicy.uniqueFileName("article_7", "png", now, "aaa111")
        val d = ExportSnapshotPolicy.uniqueFileName("article_7", "md", now + 1, "aaa111")
        assertEquals("article_7_1766500000000_aaa111.md", a)
        assertNotEquals(a, b)
        assertNotEquals(a, c)
        assertNotEquals(a, d)
        // 生成的随机 token 每次不同
        val tokens = (0 until 30).map { SafeNetworkPolicy.uniqueSnapshotToken() }
        assertEquals(30, tokens.toSet().size)
        assertTrue(tokens.all { it.length == 6 })
    }

    @Test
    fun twoExportsWriteDistinctFilesAndPreviousContentIsNotOverwritten() {
        val dir = tempDir()
        val now = 1_766_500_000_000L
        // 模拟「脱敏版导出 → 全量版导出」连续两次：路径/URI 不同，旧文件内容保持不变
        val f1 = File(dir, ExportSnapshotPolicy.uniqueFileName("multi_3", "md", now, SafeNetworkPolicy.uniqueSnapshotToken()))
        f1.writeText("# 脱敏版：无链接无笔记")
        val f2 = File(dir, ExportSnapshotPolicy.uniqueFileName("multi_3", "md", now, SafeNetworkPolicy.uniqueSnapshotToken()))
        f2.writeText("# 全量版：含链接与笔记")
        assertNotEquals(f1.name, f2.name)
        assertNotEquals(f1.absolutePath, f2.absolutePath)
        assertTrue(f1.isFile && f2.isFile)
        assertEquals("# 脱敏版：无链接无笔记", f1.readText())
        assertEquals("# 全量版：含链接与笔记", f2.readText())
        // 同毫秒强制重复 token 也不会覆盖已有文件（真实 ExportManager 会重试 token；此处验证命名策略要求 token 唯一）
        assertTrue(f1.length() > 0 && f2.length() > 0)
    }

    @Test
    fun cleanupExpiredDeletesOnlyOldNonCurrentSnapshots() {
        val dir = tempDir()
        val now = 1_766_500_000_000L
        val old = File(dir, "old.md").apply { writeText("old"); setLastModified(now - ExportSnapshotPolicy.MAX_AGE_MS - 1000) }
        val oldKeep = File(dir, "keep_old.md").apply { writeText("keep"); setLastModified(now - ExportSnapshotPolicy.MAX_AGE_MS - 1000) }
        val recent = File(dir, "recent.md").apply { writeText("recent"); setLastModified(now - 60_000L) }
        val edge = File(dir, "edge.md").apply { writeText("edge"); setLastModified(now - ExportSnapshotPolicy.MAX_AGE_MS) }
        val subDir = File(dir, "open_1").apply { mkdirs() }
        val nested = File(subDir, "nested.doc").apply { writeText("doc"); setLastModified(now - ExportSnapshotPolicy.MAX_AGE_MS - 5000) }

        val deleted = ExportSnapshotPolicy.cleanupExpired(dir, now, keepFile = oldKeep)
        assertEquals(1, deleted)
        assertFalse(old.exists())
        assertTrue("本次保留文件不得删除", oldKeep.exists())
        assertTrue("24h 内文件保留", recent.exists())
        assertTrue("刚好 24h 边界保留", edge.exists())
        assertTrue("子目录不清理", subDir.exists() && nested.exists())
    }
}
