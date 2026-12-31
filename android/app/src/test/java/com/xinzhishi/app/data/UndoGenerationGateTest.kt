package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.sql.Connection

/**
 * P0-3 回归：清空数据后新删除的文章必须可撤销（RESTORE），清空前的旧 token 失效（STALE），
 * 多次清空后仍可撤销，故障回滚后 token 保留可重试，并核对文章/批注/快照/推荐全量恢复。
 * 使用生产同款 UndoGenerationGate + UndoManager + ClearGenerationCounter + UndoRestorePolicy + 真实 SQLite 事务。
 */
class UndoGenerationGateTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val url = "https://mp.weixin.qq.com/s/undo-generation"
    private val articleId = 88L
    private data class Snap(val backup: DeletedArticle)
    private data class Fixture(
        val conn: Connection,
        val tx: JdbcSqlTransaction,
        val deleted: DeletedArticle,
        val snapshotFile: java.io.File,
    )

    private fun article() = Article(
        id = articleId,
        url = url,
        title = "清空后撤销标题",
        account = "来源号",
        publishTime = 111L,
        coverPath = null,
        summary = "摘要",
        tags = listOf("清空", "撤销"),
        folderId = 1L,
        createdAt = 222L,
        isRead = true,
        isStarred = true,
        itemType = "article",
        localFilePath = null,
        progressPercent = 30,
        progressPage = 0,
        progressSeconds = 0,
        lastReadAt = 333L,
    )

    private fun annotations(): List<ArticleAnnotation> = listOf(
        ArticleAnnotation(
            id = 31L, uuid = "u-31", articleId = articleId, quote = "清空后第一段",
            prefix = "前", suffix = "后", startOffset = 0, endOffset = 6, blockIndex = 0,
            contentHash = "hash-g", textRuleVersion = 1, color = "blue", note = "批注甲",
            revision = 2, createdAt = 100L, updatedAt = 120L,
        ),
        ArticleAnnotation(
            id = 32L, uuid = "u-32", articleId = articleId, quote = "清空后第二段",
            prefix = "", suffix = "", startOffset = -1, endOffset = -1, blockIndex = -1,
            contentHash = "hash-g", textRuleVersion = 1, color = "green", note = "批注乙",
            revision = 3, createdAt = 200L, updatedAt = 220L,
        ),
    )

    private fun count(conn: Connection, table: String): Int =
        conn.prepareStatement("SELECT COUNT(*) FROM $table").use { ps ->
            ps.executeQuery().use { rs -> rs.next(); rs.getInt(1) }
        }

    private fun recommendationImported(conn: Connection): Int =
        conn.prepareStatement("SELECT imported_to_library FROM recommendations WHERE id = 5").use { ps ->
            ps.executeQuery().use { rs ->
                assertTrue(rs.next())
                rs.getInt(1)
            }
        }

    private fun seed(active: Boolean): Fixture {
        val conn = TestSqliteFactory.openInMemory()
        val tx = JdbcSqlTransaction(conn)
        val snapFile = temp.newFile("snap_gen_${System.nanoTime()}.html")
        snapFile.writeText("<html><body><div id=\"js_content\">清空后正文</div></body></html>")
        val snap = ArticleSnapshot(
            articleId = articleId, filePath = snapFile.absolutePath,
            contentHash = "hash-g", textRuleVersion = 1, savedAt = 444L, byteSize = snapFile.length(),
        )
        val anns = annotations()
        tx.execute(
            "INSERT INTO feed_sources (id, name, type, url, enabled, created_at) VALUES (99, '测试源', 'rss', 'https://example.test/feed', 1, 1)",
        )
        tx.execute(
            "INSERT INTO recommendations (id, source_id, external_id, title, url, imported_to_library, created_at) " +
                "VALUES (5, 99, 'ext-5', '推荐卡', ?, 1, 10)",
            listOf(url),
        )
        val a = article()
        tx.insert(
            "articles",
            listOf(
                "id" to a.id, "url" to a.url, "title" to a.title, "account" to a.account,
                "publish_time" to a.publishTime, "cover_path" to null, "summary" to a.summary,
                "tags" to "[\"清空\",\"撤销\"]", "folder_id" to a.folderId, "created_at" to a.createdAt,
                "is_read" to 1, "is_starred" to 1, "read_at" to 123L, "item_type" to a.itemType,
                "local_file_path" to null, "progress_percent" to 30, "progress_page" to 0,
                "progress_seconds" to 0, "last_read_at" to 333L,
            ),
        )
        for (ann in anns) {
            tx.insert(
                "annotations",
                listOf(
                    "id" to ann.id, "uuid" to ann.uuid, "article_id" to articleId,
                    "quote" to ann.quote, "prefix" to ann.prefix, "suffix" to ann.suffix,
                    "start_offset" to ann.startOffset, "end_offset" to ann.endOffset,
                    "block_index" to ann.blockIndex, "content_hash" to ann.contentHash,
                    "text_rule_version" to ann.textRuleVersion, "color" to ann.color,
                    "note" to ann.note, "revision" to ann.revision,
                    "created_at" to ann.createdAt, "updated_at" to ann.updatedAt,
                ),
            )
        }
        tx.execute(
            "INSERT INTO article_snapshots (article_id, file_path, content_hash, text_rule_version, saved_at, byte_size) " +
                "VALUES (?, ?, ?, ?, ?, ?)",
            listOf(snap.articleId, snap.filePath, snap.contentHash, snap.textRuleVersion, snap.savedAt, snap.byteSize),
        )
        val deleted = DeletedArticle(article = a, readAt = 123L, annotations = anns, snapshot = snap)
        if (!active) {
            UndoTransactionOps.deleteRows(tx, articleId, url)
        }
        return Fixture(conn, tx, deleted, snapFile)
    }

    private fun assertDeleted(f: Fixture) {
        assertEquals(0, count(f.conn, "articles"))
        assertEquals(0, count(f.conn, "annotations"))
        assertEquals(0, count(f.conn, "article_snapshots"))
        assertEquals(0, recommendationImported(f.conn))
        assertTrue(f.snapshotFile.isFile)
    }

    private fun assertFullyRestored(f: Fixture) {
        assertEquals(1, count(f.conn, "articles"))
        f.conn.prepareStatement(
            "SELECT url, title, account, summary, tags, is_read, is_starred, read_at, progress_percent FROM articles WHERE id = ?",
        ).use { ps ->
            ps.setLong(1, articleId)
            ps.executeQuery().use { rs ->
                assertTrue(rs.next())
                assertEquals(url, rs.getString(1))
                assertEquals("清空后撤销标题", rs.getString(2))
                assertEquals("来源号", rs.getString(3))
                assertEquals("摘要", rs.getString(4))
                assertEquals("[\"清空\",\"撤销\"]", rs.getString(5))
                assertEquals(1, rs.getInt(6))
                assertEquals(1, rs.getInt(7))
                assertEquals(123L, rs.getLong(8))
                assertEquals(30, rs.getInt(9))
            }
        }
        val rows = ArrayList<List<Any?>>()
        f.conn.prepareStatement(
            "SELECT id, uuid, revision, quote, color, note, created_at FROM annotations WHERE article_id = ? ORDER BY created_at ASC, id ASC",
        ).use { ps ->
            ps.setLong(1, articleId)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    rows.add(listOf(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getLong(7)))
                }
            }
        }
        assertEquals(
            listOf(
                listOf(31L, "u-31", 2, "清空后第一段", "blue", "批注甲", 100L),
                listOf(32L, "u-32", 3, "清空后第二段", "green", "批注乙", 200L),
            ),
            rows,
        )
        f.conn.prepareStatement(
            "SELECT file_path, content_hash, text_rule_version, saved_at, byte_size FROM article_snapshots WHERE article_id = ?",
        ).use { ps ->
            ps.setLong(1, articleId)
            ps.executeQuery().use { rs ->
                assertTrue(rs.next())
                assertEquals(f.snapshotFile.absolutePath, rs.getString(1))
                assertEquals("hash-g", rs.getString(2))
                assertEquals(1, rs.getInt(3))
                assertEquals(444L, rs.getLong(4))
                assertEquals(f.snapshotFile.length(), rs.getLong(5))
            }
        }
        assertEquals(1, recommendationImported(f.conn))
    }

    @Test
    fun tokenRegisteredBeforeClearBecomesStaleAfterClear() {
        val manager = UndoManager<Snap>()
        val counter = ClearGenerationCounter()
        val gate = UndoGenerationGate(manager, counter)
        val f = seed(active = true)
        val token = gate.registerLocked(Snap(f.deleted))
        assertEquals(0L, gate.peekWithGeneration(token)?.second)

        // 清空成功 → 代次 1；清空前 token 必须 STALE 且不再可恢复
        counter.onEvent(DataMutationEvent.CLEAR_SUCCEEDED)
        assertEquals(1L, gate.currentGeneration())
        val entry = gate.peekWithGeneration(token)
        assertNotNull(entry)
        assertEquals(
            UndoRestoreDecision.STALE,
            UndoRestorePolicy.decide(entry!!.second, gate.currentGeneration(), urlExists = false),
        )
        // 对照：若按旧实现默认 generation=0 登记，清空后同样 STALE（证明必须显式传当前代次）
        val legacyToken = manager.register(Snap(f.deleted))
        assertNull(manager.undo(legacyToken, currentGeneration = gate.currentGeneration()))
        gate.remove(token)
        assertNull(gate.peekWithGeneration(token))
    }

    @Test
    fun deleteAfterClearRestoresArticleAnnotationsSnapshotAndRecommendation() {
        val manager = UndoManager<Snap>()
        val counter = ClearGenerationCounter()
        val gate = UndoGenerationGate(manager, counter)
        // 先清空一次（代次 1），再新建文章并删除 → registerLocked 必须写入当前代次 1
        counter.onEvent(DataMutationEvent.CLEAR_SUCCEEDED)
        val f = seed(active = false)
        assertDeleted(f)
        val token = gate.registerLocked(Snap(f.deleted))
        val entry = gate.peekWithGeneration(token)!!
        assertEquals(1L, entry.second)
        assertEquals(
            UndoRestoreDecision.RESTORE,
            UndoRestorePolicy.decide(entry.second, gate.currentGeneration(), urlExists = false),
        )
        UndoTransactionOps.restore(f.tx, entry.first.backup)
        gate.remove(token)
        assertNull(gate.peekWithGeneration(token))
        assertFullyRestored(f)
    }

    @Test
    fun multipleClearsThenDeleteStillRestores() {
        val manager = UndoManager<Snap>()
        val counter = ClearGenerationCounter()
        val gate = UndoGenerationGate(manager, counter)
        repeat(3) { counter.onEvent(DataMutationEvent.CLEAR_SUCCEEDED) }
        assertEquals(3L, gate.currentGeneration())
        val f = seed(active = false)
        val token = gate.registerLocked(Snap(f.deleted))
        val entry = gate.peekWithGeneration(token)!!
        assertEquals(3L, entry.second)
        assertEquals(
            UndoRestoreDecision.RESTORE,
            UndoRestorePolicy.decide(entry.second, gate.currentGeneration(), urlExists = false),
        )
        UndoTransactionOps.restore(f.tx, entry.first.backup)
        gate.remove(token)
        assertFullyRestored(f)
    }

    @Test
    fun restoreFailureAfterClearKeepsTokenAndRetryRestoresAll() {
        val manager = UndoManager<Snap>()
        val counter = ClearGenerationCounter()
        val gate = UndoGenerationGate(manager, counter)
        counter.onEvent(DataMutationEvent.CLEAR_SUCCEEDED)
        val f = seed(active = false)
        val token = gate.registerLocked(Snap(f.deleted))
        val entry = gate.peekWithGeneration(token)!!
        assertEquals(1L, entry.second)
        // 注入中间批注插入失败：整组事务回滚，token 与快照保留
        try {
            var seen = 0
            UndoTransactionOps.restore(
                FailingSqlTransaction(
                    f.tx,
                    failInsertWhen = { table, _ ->
                        if (table == "annotations") {
                            seen++
                            seen == 2
                        } else {
                            false
                        }
                    },
                ),
                entry.first.backup,
            )
            fail("expected injected failure")
        } catch (e: IllegalStateException) {
            assertTrue(e.message?.contains("injected") == true)
        }
        assertDeleted(f)
        val still = gate.peekWithGeneration(token)
        assertNotNull("token must be kept for retry", still)
        assertEquals(1L, still!!.second)
        assertEquals(
            UndoRestoreDecision.RESTORE,
            UndoRestorePolicy.decide(still.second, gate.currentGeneration(), urlExists = false),
        )
        // 重试成功后才移除 token，并完整恢复
        UndoTransactionOps.restore(f.tx, still.first.backup)
        gate.remove(token)
        assertNull(gate.peekWithGeneration(token))
        assertFullyRestored(f)
    }
}
