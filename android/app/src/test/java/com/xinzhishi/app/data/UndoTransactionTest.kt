package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * P0-3 故障注入回归：整组撤销恢复（文章+逐条批注+快照行+推荐同步）必须在同一事务内；
 * 首条/中间批注、快照行、推荐同步任一失败全部回滚且 token 可重试；删除路径同样原子。
 */
class UndoTransactionTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val url = "https://mp.weixin.qq.com/s/undo-txn"
    private val articleId = 77L

    private data class Fixture(
        val conn: java.sql.Connection,
        val tx: JdbcSqlTransaction,
        val deleted: DeletedArticle,
        val snapshotFile: java.io.File,
    )

    private fun article(): Article = Article(
        id = articleId,
        url = url,
        title = "撤销事务标题",
        account = "来源号",
        publishTime = 111L,
        coverPath = null,
        summary = "正文摘要",
        tags = listOf("事务", "批注"),
        folderId = 1L,
        createdAt = 222L,
        isRead = true,
        isStarred = true,
        itemType = "article",
        localFilePath = null,
        progressPercent = 40,
        progressPage = 2,
        progressSeconds = 0,
        lastReadAt = 333L,
    )

    private fun annotations(): List<ArticleAnnotation> = listOf(
        ArticleAnnotation(
            id = 11L, uuid = "u-11", articleId = articleId, quote = "第一段摘录",
            prefix = "前", suffix = "后", startOffset = 0, endOffset = 5, blockIndex = 0,
            contentHash = "hash-1", textRuleVersion = 1, color = "blue", note = "批注一",
            revision = 2, createdAt = 100L, updatedAt = 120L,
        ),
        ArticleAnnotation(
            id = 12L, uuid = "u-12", articleId = articleId, quote = "第二段摘录",
            prefix = "", suffix = "", startOffset = -1, endOffset = -1, blockIndex = -1,
            contentHash = "hash-1", textRuleVersion = 1, color = "green", note = "",
            revision = 3, createdAt = 200L, updatedAt = 220L,
        ),
        ArticleAnnotation(
            id = 13L, uuid = "u-13", articleId = articleId, quote = "第三段摘录",
            prefix = "甲", suffix = "乙", startOffset = 6, endOffset = 11, blockIndex = 1,
            contentHash = "hash-1", textRuleVersion = 1, color = "pink", note = "批注三",
            revision = 1, createdAt = 300L, updatedAt = 300L,
        ),
    )

    private fun seed(active: Boolean): Fixture {
        val conn = TestSqliteFactory.openInMemory()
        val tx = JdbcSqlTransaction(conn)
        val snapFile = temp.newFile("snap_${System.nanoTime()}.html")
        snapFile.writeText("<html><body><div id=\"js_content\">正文</div></body></html>")
        val snap = ArticleSnapshot(
            articleId = articleId, filePath = snapFile.absolutePath,
            contentHash = "hash-1", textRuleVersion = 1, savedAt = 444L, byteSize = snapFile.length(),
        )
        val anns = annotations()
        // 预置 feed source + recommendation（已收藏标记初始为 1）
        tx.execute(
            "INSERT INTO feed_sources (id, name, type, url, enabled, created_at) VALUES (99, '测试源', 'rss', 'https://example.test/feed', 1, 1)",
        )
        tx.execute(
            "INSERT INTO recommendations (id, source_id, external_id, title, url, imported_to_library, created_at) " +
                "VALUES (5, 99, 'ext-5', '推荐卡', ?, 1, 10)",
            listOf(url),
        )
        val a = article()
        val txOps = tx
        val restoredId = txOps.insert(
            "articles",
            listOf(
                "id" to a.id, "url" to a.url, "title" to a.title, "account" to a.account,
                "publish_time" to a.publishTime, "cover_path" to null, "summary" to a.summary,
                "tags" to "[\"事务\",\"批注\"]", "folder_id" to a.folderId, "created_at" to a.createdAt,
                "is_read" to 1, "is_starred" to 1, "read_at" to 123L, "item_type" to a.itemType,
                "local_file_path" to null, "progress_percent" to 40, "progress_page" to 2,
                "progress_seconds" to 0, "last_read_at" to 333L,
            ),
        )
        assertEquals(articleId, restoredId)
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
        val deleted = DeletedArticle(
            article = a,
            readAt = 123L,
            annotations = anns,
            snapshot = snap,
        )
        if (!active) {
            UndoTransactionOps.deleteRows(tx, articleId, url)
            assertEquals(0, count(conn, "articles"))
            assertEquals(0, count(conn, "annotations"))
            assertEquals(0, count(conn, "article_snapshots"))
            assertEquals(0, recommendationImported(conn))
        }
        return Fixture(conn, tx, deleted, snapFile)
    }

    private fun count(conn: java.sql.Connection, table: String): Int =
        conn.prepareStatement("SELECT COUNT(*) FROM $table").use { ps ->
            ps.executeQuery().use { rs -> rs.next(); rs.getInt(1) }
        }

    private fun recommendationImported(conn: java.sql.Connection): Int =
        conn.prepareStatement("SELECT imported_to_library FROM recommendations WHERE id = 5").use { ps ->
            ps.executeQuery().use { rs ->
                assertTrue(rs.next())
                rs.getInt(1)
            }
        }

    private fun assertDeletedState(f: Fixture) {
        assertEquals(0, count(f.conn, "articles"))
        assertEquals(0, count(f.conn, "annotations"))
        assertEquals(0, count(f.conn, "article_snapshots"))
        assertEquals(0, recommendationImported(f.conn))
        assertTrue("snapshot file must be kept for retry", f.snapshotFile.isFile)
    }

    private fun assertRestored(f: Fixture) {
        assertEquals(1, count(f.conn, "articles"))
        val f2 = f
        f.conn.prepareStatement(
            "SELECT id, url, title, account, publish_time, summary, tags, folder_id, created_at, " +
                "is_read, is_starred, read_at, item_type, progress_percent, progress_page, last_read_at " +
                "FROM articles WHERE id = ?",
        ).use { ps ->
            ps.setLong(1, articleId)
            ps.executeQuery().use { rs ->
                assertTrue(rs.next())
                assertEquals(articleId, rs.getLong(1))
                assertEquals(url, rs.getString(2))
                assertEquals("撤销事务标题", rs.getString(3))
                assertEquals("来源号", rs.getString(4))
                assertEquals(111L, rs.getLong(5))
                assertEquals("正文摘要", rs.getString(6))
                assertEquals("[\"事务\",\"批注\"]", rs.getString(7))
                assertEquals(1L, rs.getLong(8))
                assertEquals(222L, rs.getLong(9))
                assertEquals(1, rs.getInt(10))
                assertEquals(1, rs.getInt(11))
                assertEquals(123L, rs.getLong(12))
                assertEquals("article", rs.getString(13))
                assertEquals(40, rs.getInt(14))
                assertEquals(2, rs.getInt(15))
                assertEquals(333L, rs.getLong(16))
            }
        }
        val rows = ArrayList<List<Any?>>()
        f.conn.prepareStatement(
            "SELECT id, uuid, revision, quote, color, note, start_offset, end_offset, created_at, updated_at " +
                "FROM annotations WHERE article_id = ? ORDER BY created_at ASC, id ASC",
        ).use { ps ->
            ps.setLong(1, articleId)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    rows.add(
                        listOf(
                            rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4),
                            rs.getString(5), rs.getString(6), rs.getInt(7), rs.getInt(8),
                            rs.getLong(9), rs.getLong(10),
                        ),
                    )
                }
            }
        }
        assertEquals(
            listOf(
                listOf(11L, "u-11", 2, "第一段摘录", "blue", "批注一", 0, 5, 100L, 120L),
                listOf(12L, "u-12", 3, "第二段摘录", "green", "", -1, -1, 200L, 220L),
                listOf(13L, "u-13", 1, "第三段摘录", "pink", "批注三", 6, 11, 300L, 300L),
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
                assertEquals("hash-1", rs.getString(2))
                assertEquals(1, rs.getInt(3))
                assertEquals(444L, rs.getLong(4))
                assertEquals(f.snapshotFile.length(), rs.getLong(5))
            }
        }
        assertEquals(1, recommendationImported(f.conn))
    }

    private fun assertRestoreFailsAndRetries(name: String, fail: (SqlTransaction) -> SqlTransaction) {
        val f = seed(active = false)
        try {
            UndoTransactionOps.restore(fail(f.tx), f.deleted)
            fail("expected injected failure: $name")
        } catch (e: IllegalStateException) {
            assertTrue("failure should be injected: $name", e.message?.contains("injected") == true)
        }
        assertDeletedState(f)
        // 重试（无故障）完整恢复原 UUID/修订/顺序/正文/快照/推荐标记
        UndoTransactionOps.restore(f.tx, f.deleted)
        assertRestored(f)
    }

    @Test
    fun restoreRollsBackOnFirstAnnotationFailureAndRetryRestoresAll() {
        assertRestoreFailsAndRetries("first annotation") { base ->
            var seen = 0
            FailingSqlTransaction(
                base,
                failInsertWhen = { table, values ->
                    if (table == "annotations") {
                        seen++
                        seen == 1
                    } else {
                        false
                    }
                },
            )
        }
    }

    @Test
    fun restoreRollsBackOnMiddleAnnotationFailureAndRetryRestoresAll() {
        assertRestoreFailsAndRetries("middle annotation") { base ->
            var seen = 0
            FailingSqlTransaction(
                base,
                failInsertWhen = { table, _ ->
                    if (table == "annotations") {
                        seen++
                        seen == 2
                    } else {
                        false
                    }
                },
            )
        }
    }

    @Test
    fun restoreRollsBackOnSnapshotRowFailureAndRetryRestoresAll() {
        assertRestoreFailsAndRetries("snapshot row") { base ->
            FailingSqlTransaction(
                base,
                failExecuteWhen = { sql, _ -> sql.contains("INSERT OR REPLACE INTO article_snapshots") },
            )
        }
    }

    @Test
    fun restoreRollsBackOnRecommendationSyncFailureAndRetryRestoresAll() {
        assertRestoreFailsAndRetries("recommendation sync") { base ->
            FailingSqlTransaction(
                base,
                failExecuteWhen = { sql, _ -> sql.contains("UPDATE recommendations") },
            )
        }
    }

    @Test
    fun deleteRowsIsAtomicAcrossAnnotationsSnapshotArticleAndRecommendation() {
        val f = seed(active = true)
        // 删除文章步骤失败：之前已删除的批注/快照必须一并回滚
        try {
            UndoTransactionOps.deleteRows(
                FailingSqlTransaction(
                    f.tx,
                    failExecuteWhen = { sql, _ -> sql.startsWith("DELETE FROM articles") },
                ),
                articleId,
                url,
            )
            fail("expected delete failure")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("injected"))
        }
        assertEquals(1, count(f.conn, "articles"))
        assertEquals(3, count(f.conn, "annotations"))
        assertEquals(1, count(f.conn, "article_snapshots"))
        assertEquals(1, recommendationImported(f.conn))

        // 推荐同步步骤失败：全部删除回滚
        try {
            UndoTransactionOps.deleteRows(
                FailingSqlTransaction(
                    f.tx,
                    failExecuteWhen = { sql, _ -> sql.contains("UPDATE recommendations") },
                ),
                articleId,
                url,
            )
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("injected"))
        }
        assertEquals(1, count(f.conn, "articles"))
        assertEquals(3, count(f.conn, "annotations"))
        assertEquals(1, count(f.conn, "article_snapshots"))
        assertEquals(1, recommendationImported(f.conn))

        // 正常删除：同事务提交并同步推荐标记
        UndoTransactionOps.deleteRows(f.tx, articleId, url)
        assertEquals(0, count(f.conn, "articles"))
        assertEquals(0, count(f.conn, "annotations"))
        assertEquals(0, count(f.conn, "article_snapshots"))
        assertEquals(0, recommendationImported(f.conn))
        assertNull(f.conn.prepareStatement("SELECT id FROM articles WHERE id = 77").use { ps ->
            ps.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else null }
        })
        assertNotNull(f.snapshotFile)
    }
}
