package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class DocumentImportCoordinatorTest {
    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    private class FakeDb(private val lock: Any) {
        val records = LinkedHashMap<Long, StoredDocument>()
        private val seq = AtomicLong(100)
        fun find(url: String): StoredDocument? = synchronized(lock) { records.values.firstOrNull { it.url == url } }
        fun insert(candidate: DocumentImportCandidate, localPath: String, coverPath: String?): StoredDocument? = synchronized(lock) {
            if (records.values.any { it.url == candidate.url }) return null
            val rec = StoredDocument(
                id = seq.incrementAndGet(),
                url = candidate.url,
                kindKey = candidate.kindKey,
                localPath = localPath,
                coverPath = coverPath,
                title = candidate.title,
                summary = candidate.summary,
            )
            records[rec.id] = rec
            rec
        }
        fun relink(existing: StoredDocument, localPath: String, coverPath: String?): StoredDocument? = synchronized(lock) {
            val cur = records[existing.id] ?: return null
            val updated = cur.copy(
                localPath = localPath,
                coverPath = coverPath ?: cur.coverPath,
                summary = cur.summary.ifBlank { "PDF 文档 · 共 5 页 · 测试文档.pdf" },
            )
            records[existing.id] = updated
            updated
        }
    }

    private fun candidate(
        docs: File,
        token: String,
        content: ByteArray = "PDF-CONTENT-SAME".toByteArray(),
        withCover: Boolean = true,
        includeTempOnDisk: Boolean = true,
    ): DocumentImportCandidate {
        val tmp = File(docs, ".tmp_$token")
        if (includeTempOnDisk) tmp.writeBytes(content)
        val cover = if (withCover) File(docs, ".tmp_cover_$token.jpg").apply { writeBytes(ByteArray(64) { 9 }) } else null
        return DocumentImportCandidate(
            url = "local://pdf/hash123",
            kindKey = "pdf",
            hash = "hash123",
            safeName = "测试文档.pdf",
            title = "测试文档",
            account = "本地文件",
            summary = "PDF 文档 · 共 5 页 · 测试文档.pdf",
            createdAt = 1_700_000_000_000L,
            tempFile = tmp,
            tempCover = cover,
        )
    }

    @Test
    fun concurrentSameContentImportKeepsSingleRecordAndOriginalFileIntact() {
        val root = tempDir("import-race")
        val docs = File(root, "documents").apply { mkdirs() }
        val covers = File(root, "covers").apply { mkdirs() }
        val lock = Any()
        val db = FakeDb(lock)
        val coordinator = DocumentImportCoordinator(
            documentsDir = docs,
            coversDir = covers,
            lock = lock,
            findExisting = { url -> db.find(url) },
            insertNew = { cand, path, cover -> db.insert(cand, path, cover) },
            updateRelinked = { existing, path, cover -> db.relink(existing, path, cover) },
        )
        val c1 = candidate(docs, "t1")
        val c2 = candidate(docs, "t2")
        val expectedContent = c1.tempFile.readBytes()
        // 两个任务同时过首查（各自独立 temp 文件），锁内竞争发布
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val f1 = pool.submit<DocumentPublishOutcome> { start.await(); coordinator.publish(c1) }
        val f2 = pool.submit<DocumentPublishOutcome> { start.await(); coordinator.publish(c2) }
        start.countDown()
        val o1 = f1.get(10, TimeUnit.SECONDS)
        val o2 = f2.get(10, TimeUnit.SECONDS)
        pool.shutdownNow()

        val outcomes = listOf(o1, o2)
        assertEquals(1, outcomes.count { it is DocumentPublishOutcome.Added })
        assertEquals(1, outcomes.count { it is DocumentPublishOutcome.Exists })
        // 数据库仅一条记录
        assertEquals(1, db.records.size)
        val rec = db.records.values.first()
        val target = File(rec.localPath!!)
        assertTrue("正式原件必须存在", target.isFile)
        assertEquals("正式原件内容不得被第二次清理/覆盖", String(expectedContent), String(target.readBytes()))
        val cover = File(rec.coverPath!!)
        assertTrue("封面必须存在", cover.isFile && cover.length() > 0)
        // 两个任务的临时文件与临时封面均已清理
        val leftovers = (docs.listFiles()?.map { it.name }.orEmpty() + covers.listFiles()?.map { it.name }.orEmpty())
            .filter { it.startsWith(".tmp") }
        assertTrue("临时文件应清理: $leftovers", leftovers.isEmpty())
        // 仅一个正式文件、一个正式封面
        assertEquals(1, File(docs, "pdf/hash123").listFiles()?.size ?: 0)
        assertEquals(1, covers.listFiles()?.size ?: 0)
        // 重复再导同内容（第三个任务）仍 Exists，且不删除已入库原件
        val c3 = candidate(docs, "t3")
        val o3 = coordinator.publish(c3)
        assertTrue(o3 is DocumentPublishOutcome.Exists)
        assertTrue(target.isFile)
        assertEquals(String(expectedContent), String(target.readBytes()))
        assertEquals(1, db.records.size)
        assertFalse(c3.tempFile.exists())
        assertFalse(c3.tempCover!!.exists())
        // 若最初仅一个任务通过：补一个首查命中真实条目的直接 Exists 场景
        val existing = db.find("local://pdf/hash123")
        assertNotNull(existing)
    }

    @Test
    fun placeholderWithMissingOriginalIsRelinkedReusingExistingRowAndProgress() {
        val root = tempDir("import-relink")
        val docs = File(root, "documents").apply { mkdirs() }
        val covers = File(root, "covers").apply { mkdirs() }
        val lock = Any()
        val missingPath = File(docs, "pdf/hash123/测试文档.pdf").absolutePath // 文件不存在
        val existing = StoredDocument(
            id = 42,
            url = "local://pdf/hash123",
            kindKey = "pdf",
            localPath = missingPath,
            coverPath = null,
            title = "恢复的标题",
            summary = "我的个人笔记（已编辑）",
            progressPercent = 60,
            progressPage = 3,
            progressSeconds = 0,
            lastReadAt = 123456L,
        )
        val store = LinkedHashMap<Long, StoredDocument>().apply { put(42, existing) }
        val coordinator = DocumentImportCoordinator(
            documentsDir = docs,
            coversDir = covers,
            lock = lock,
            findExisting = { url -> store.values.firstOrNull { it.url == url } },
            insertNew = { _, _, _ -> error("命中占位条目不应新增记录") },
            updateRelinked = { cur, localPath, coverPath ->
                val updated = cur.copy(localPath = localPath, coverPath = coverPath ?: cur.coverPath)
                store[cur.id] = updated
                updated
            },
        )
        val c = candidate(docs, "relink", content = "NEW-ORIGINAL".toByteArray())
        val outcome = coordinator.publish(c)
        assertTrue("应复用占位条目而不是判重拒绝: $outcome", outcome is DocumentPublishOutcome.Added && outcome.relinked)
        assertEquals(1, store.size)
        val rec = store[42]!!
        assertTrue(File(rec.localPath!!).isFile)
        assertEquals("NEW-ORIGINAL", String(File(rec.localPath!!).readBytes()))
        // 原 id/标题/笔记/进度保留
        assertEquals(42L, rec.id)
        assertEquals("恢复的标题", rec.title)
        assertEquals("我的个人笔记（已编辑）", rec.summary)
        assertEquals(60, rec.progressPercent)
        assertEquals(3, rec.progressPage)
        assertEquals(123456L, rec.lastReadAt)
        assertNotNull(rec.coverPath)
        assertTrue(File(rec.coverPath!!).isFile)
        assertFalse(c.tempFile.exists())
        assertFalse(c.tempCover!!.exists())
        // 已恢复原件后再次导入同内容 → Exists，不再覆盖原件
        val c2 = candidate(docs, "relink2", content = "OTHER".toByteArray())
        val o2 = coordinator.publish(c2)
        assertTrue(o2 is DocumentPublishOutcome.Exists)
        assertEquals("NEW-ORIGINAL", String(File(rec.localPath!!).readBytes()))
        assertEquals(1, store.size)
        assertFalse(c2.tempFile.exists())
        assertFalse(c2.tempCover!!.exists())
    }

    @Test
    fun blankLocalPathPlaceholderAlsoRelinksAndStalePrecheckCleansTemp() {
        val root = tempDir("import-blank")
        val docs = File(root, "documents").apply { mkdirs() }
        val covers = File(root, "covers").apply { mkdirs() }
        val lock = Any()
        val placeholder = StoredDocument(
            id = 7, url = "local://pdf/hash123", kindKey = "pdf", localPath = null, coverPath = null,
            title = "占位", summary = "", progressPercent = 0, progressPage = 3, progressSeconds = 0, lastReadAt = 9L,
        )
        val store = LinkedHashMap<Long, StoredDocument>().apply { put(7, placeholder) }
        var stale = false
        val coordinator = DocumentImportCoordinator(
            documentsDir = docs,
            coversDir = covers,
            lock = lock,
            findExisting = { url -> store.values.firstOrNull { it.url == url } },
            insertNew = { _, _, _ -> null },
            updateRelinked = { cur, path, cover ->
                val updated = cur.copy(localPath = path, coverPath = cover)
                store[cur.id] = updated
                updated
            },
            precheckLocked = { if (stale) "数据已清空，本次导入已取消" else null },
        )
        val c = candidate(docs, "blank")
        val out = coordinator.publish(c)
        assertTrue(out is DocumentPublishOutcome.Added && out.relinked)
        assertEquals(7L, store[7]!!.id)
        assertEquals(3, store[7]!!.progressPage)
        assertTrue(File(store[7]!!.localPath!!).isFile)

        // 锁内前置检查失败（数据已清空）：取消发布并清理本次临时文件，不触碰已入库原件
        stale = true
        val before = File(store[7]!!.localPath!!).readBytes()
        val c2 = candidate(docs, "stale")
        val out2 = coordinator.publish(c2)
        assertTrue(out2 is DocumentPublishOutcome.Error && out2.message.contains("已清空"))
        assertFalse(c2.tempFile.exists())
        assertFalse(c2.tempCover!!.exists())
        assertEquals(1, store.size)
        assertEquals(String(before), String(File(store[7]!!.localPath!!).readBytes()))
    }

    @Test
    fun reimportCorrectsWrongStoredItemTypeToActualValidatedKind() {
        // 旧版还原/历史错误记录：url 是 local://pdf/... 但 item_type 仍是 article，且原件缺失
        val root = tempDir("import-typefix")
        val docs = File(root, "documents").apply { mkdirs() }
        val covers = File(root, "covers").apply { mkdirs() }
        val lock = Any()
        val wrong = StoredDocument(
            id = 88, url = "local://pdf/hash123", kindKey = "article", localPath = null, coverPath = null,
            title = "旧记录", summary = "保留笔记", progressPercent = 60, progressPage = 3, lastReadAt = 5L,
        )
        val store = LinkedHashMap<Long, StoredDocument>().apply { put(88, wrong) }
        lateinit var currentKind: String
        val coordinator = DocumentImportCoordinator(
            documentsDir = docs,
            coversDir = covers,
            lock = lock,
            findExisting = { url -> store.values.firstOrNull { it.url == url } },
            insertNew = { _, _, _ -> error("命中占位条目不应新增记录") },
            updateRelinked = { cur, path, cover ->
                val updated = cur.copy(
                    kindKey = currentKind,
                    localPath = path,
                    coverPath = cover ?: cur.coverPath,
                    summary = if (cur.summary.isBlank()) "PDF 文档 · 共 5 页 · 测试文档.pdf" else cur.summary,
                )
                store[cur.id] = updated
                updated
            },
        )
        val c = candidate(docs, "fix1")
        currentKind = c.kindKey
        val out = coordinator.publish(c)
        assertTrue("应复用占位记录并纠正类型: $out", out is DocumentPublishOutcome.Added && out.relinked)
        val fixed = store[88]!!
        assertEquals(1, store.size)
        assertEquals(88L, fixed.id)
        assertEquals("pdf", fixed.kindKey)
        assertEquals("保留笔记", fixed.summary)
        assertEquals(3, fixed.progressPage)
        assertEquals(60, fixed.progressPercent)
        assertTrue(File(fixed.localPath!!).isFile)

        // 旧记录 item_type=article 但本地原件尚在（非占位）也必须走类型纠正，而非直接 Exists 留下错误类型
        val root2 = tempDir("import-typefix2")
        val docs2 = File(root2, "documents").apply { mkdirs() }
        val covers2 = File(root2, "covers").apply { mkdirs() }
        val lock2 = Any()
        val existingFile = File(docs2, "pdf/hash123/测试文档.pdf")
        existingFile.parentFile?.mkdirs()
        existingFile.writeBytes("PDF-CONTENT-SAME".toByteArray())
        val wrongIntact = StoredDocument(
            id = 99, url = "local://pdf/hash123", kindKey = "article",
            localPath = existingFile.absolutePath, coverPath = null, title = "旧记录2", summary = "笔记2",
            progressPercent = 20, progressPage = 1, lastReadAt = 6L,
        )
        val store2 = LinkedHashMap<Long, StoredDocument>().apply { put(99, wrongIntact) }
        var kind2 = ""
        val coordinator2 = DocumentImportCoordinator(
            documentsDir = docs2,
            coversDir = covers2,
            lock = lock2,
            findExisting = { url -> store2.values.firstOrNull { it.url == url } },
            insertNew = { _, _, _ -> error("不应新增") },
            updateRelinked = { cur, path, cover ->
                val updated = cur.copy(kindKey = kind2, localPath = path, coverPath = cover ?: cur.coverPath)
                store2[cur.id] = updated
                updated
            },
        )
        val c2 = candidate(docs2, "fix2")
        kind2 = c2.kindKey
        val out2 = coordinator2.publish(c2)
        assertTrue("类型不一致的非占位旧记录应纠正而非 Exists: $out2", out2 is DocumentPublishOutcome.Added)
        assertEquals(1, store2.size)
        assertEquals("pdf", store2[99]!!.kindKey)
        assertEquals(99L, store2[99]!!.id)
        assertEquals(1, store2[99]!!.progressPage)
        assertTrue(existingFile.isFile)
        assertEquals("PDF-CONTENT-SAME", String(existingFile.readBytes()))
        assertFalse(c2.tempFile.exists())
    }

    @Test
    fun relinkRejectsMismatchedOriginalWithoutInsertingOrOverwritingTarget() {
        val root = tempDir("relink-mismatch")
        val docs = File(root, "documents").apply { mkdirs() }
        val covers = File(root, "covers").apply { mkdirs() }
        val lock = Any()
        val targetUrl = "local://pdf/hash-target"
        val target = StoredDocument(
            id = 42, url = targetUrl, kindKey = "pdf", localPath = null, coverPath = null,
            title = "目标记录", summary = "原有笔记", progressPercent = 60, progressPage = 3, lastReadAt = 7L,
        )
        val store = LinkedHashMap<Long, StoredDocument>().apply { put(42, target) }
        val wrongContent = DocumentImportCandidate(
            url = "local://pdf/hash-other",
            kindKey = "pdf",
            hash = "hash-other",
            safeName = "其它.pdf",
            title = "其它",
            account = "本地文件",
            summary = "其它 PDF",
            createdAt = 1_700_000_000_000L,
            tempFile = File(docs, ".tmp_other").apply { writeBytes("OTHER-PDF-CONTENT".toByteArray()) },
            tempCover = File(docs, ".tmp_cover_other.jpg").apply { writeBytes(ByteArray(8) { 1 }) },
        )
        val coordinator = DocumentImportCoordinator(
            documentsDir = docs,
            coversDir = covers,
            lock = lock,
            findExisting = { url -> store.values.firstOrNull { it.url == url } },
            insertNew = { _, _, _ -> error("选错原件绝不能插入新记录") },
            updateRelinked = { _, _, _ -> error("选错原件绝不能覆盖目标记录") },
            precheckLocked = {
                val cur = store[42]
                DocumentRelinkPolicy.precheckMessage(cur, 42, wrongContent.url)
            },
        )
        val outcome = coordinator.publish(wrongContent)
        assertTrue(outcome is DocumentPublishOutcome.Error)
        assertEquals(DocumentRelinkPolicy.MISMATCH_MESSAGE, (outcome as DocumentPublishOutcome.Error).message)
        assertEquals("所选文件与当前记录不匹配，未覆盖原记录", outcome.message)
        assertEquals(1, store.size)
        assertEquals(target, store[42])
        assertFalse(wrongContent.tempFile.exists())
        assertFalse(wrongContent.tempCover!!.exists())
        assertTrue("不能创建新内容目录", docs.listFiles().orEmpty().none { it.name == "pdf" && File(it, "hash-other").exists() })

        // 策略层：ID / URL 任一不一致都拒绝；完全匹配通过
        assertNull(DocumentRelinkPolicy.precheckMessage(target, 42, targetUrl))
        assertEquals(DocumentRelinkPolicy.MISMATCH_MESSAGE, DocumentRelinkPolicy.precheckMessage(target, 42, "local://pdf/hash-other"))
        assertEquals(DocumentRelinkPolicy.TARGET_MISSING_MESSAGE, DocumentRelinkPolicy.precheckMessage(null, 42, targetUrl))
        assertEquals(DocumentRelinkPolicy.TARGET_MISSING_MESSAGE, DocumentRelinkPolicy.precheckMessage(target.copy(id = 43), 42, targetUrl))
        val published = StoredDocument(id = 42, url = targetUrl, kindKey = "pdf", localPath = "/x/a.pdf", coverPath = null)
        assertTrue(DocumentRelinkPolicy.matchesPublishedRecord(42, targetUrl, published))
        assertFalse(DocumentRelinkPolicy.matchesPublishedRecord(42, targetUrl, published.copy(id = 43)))
        assertFalse(DocumentRelinkPolicy.matchesPublishedRecord(42, targetUrl, published.copy(url = "local://pdf/other")))
    }
}
