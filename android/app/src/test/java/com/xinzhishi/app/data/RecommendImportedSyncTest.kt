package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/**
 * 真实内存 SQLite（sqlite-jdbc）验证生产同步 SQL（RecommendImportedSync）：
 * - 兼容 3.0-rc1 升级残留：imported_to_library=1 但收藏库无同 URL 文章 → 同步为 0；
 * - 同 URL 文章真实存在而标记为 0 → 同步为 1；
 * - 删除文章后按 URL 复位为 0，撤销恢复文章后按 URL 恢复为 1，且不影响其它 URL 的推荐行。
 */
class RecommendImportedSyncTest {
    private fun openMemory(): Connection {
        Class.forName("org.sqlite.JDBC")
        return DriverManager.getConnection("jdbc:sqlite::memory:")
    }

    private fun exec(conn: Connection, sql: String) {
        conn.createStatement().use { it.execute(sql) }
    }

    private fun syncAll(conn: Connection) {
        exec(conn, RecommendImportedSync.SYNC_ALL_SQL)
    }

    private fun syncUrl(conn: Connection, url: String) {
        conn.prepareStatement(RecommendImportedSync.SYNC_BY_URL_SQL).use { ps ->
            ps.setString(1, url)
            ps.executeUpdate()
        }
    }

    private fun imported(conn: Connection, externalId: String): Int =
        conn.prepareStatement("SELECT imported_to_library FROM recommendations WHERE external_id = ?").use { ps ->
            ps.setString(1, externalId)
            ps.executeQuery().use { rs ->
                rs.next()
                rs.getInt(1)
            }
        }

    private fun insertArticle(conn: Connection, url: String) {
        exec(
            conn,
            "INSERT INTO articles (url, title, folder_id, created_at) " +
                "VALUES ('$url', 'Article', 1, 1)",
        )
    }

    @Test
    fun importSelectRequiresMatchingIdUrlAndLiveSource() {
        openMemory().use { conn ->
            for (sql in DatabaseSchema.createStatements()) exec(conn, sql)
            exec(conn, "INSERT INTO recommendations (id, source_id, external_id, title, url, created_at) " +
                "VALUES (7, 1, 'x', '论文', 'https://example.org/paper', 1)")
            fun present(id: Long = 7, url: String = "https://example.org/paper", source: Long = 1) =
                conn.prepareStatement(ArticleRepository.CURRENT_RECOMMENDATION_SQL).use { statement ->
                    statement.setLong(1, id)
                    statement.setString(2, url)
                    statement.setLong(3, source)
                    statement.executeQuery().use { it.next() }
                }
            assertEquals(true, present())
            assertEquals(false, present(id = 8))
            assertEquals(false, present(url = "https://example.org/replaced"))
            assertEquals(false, present(source = 2))
            exec(conn, "DELETE FROM feed_sources WHERE id = 1")
            assertEquals(false, present())
        }
    }

    @Test
    fun syncSqlReconcilesRc1StaleMarkersAndDeleteUndoTransitions() {
        openMemory().use { conn ->
            for (sql in DatabaseSchema.createStatements()) exec(conn, sql)
            exec(conn, "INSERT INTO folders (id, name, created_at, sort_order) VALUES (1, '未分类', 1, 0)")
            val sourceId = conn.createStatement().use { st ->
                st.executeQuery("SELECT id FROM feed_sources WHERE type = 'arxiv' LIMIT 1").use { rs ->
                    rs.next()
                    rs.getLong(1)
                }
            }
            assertEquals(1L, sourceId)

            fun insertRec(externalId: String, url: String, imported: Int) {
                exec(
                    conn,
                    "INSERT INTO recommendations (source_id, external_id, title, description, url, " +
                        "imported_to_library, created_at) VALUES ($sourceId, '$externalId', 'Paper', '', " +
                        "'$url', $imported, 1)",
                )
            }

            val urlA = "https://arxiv.org/abs/2612.90001v1"
            val urlB = "https://arxiv.org/abs/2612.90002v1"
            val urlC = "https://arxiv.org/abs/2612.90003v1"
            val urlD = "https://arxiv.org/abs/2612.90004v1"
            // stub：rc1 升级残留（标记=1 无文章）
            insertRec("stub-a", urlA, 1)
            // kept：标记=1 且有文章
            insertRec("kept-b", urlB, 1)
            insertArticle(conn, urlB)
            // existing：标记=0 但有文章
            insertRec("existing-c", urlC, 0)
            insertArticle(conn, urlC)
            // stale-d：另一条未同步的残留标记，用于验证按 URL 同步不影响其它行
            insertRec("stale-d", urlD, 1)

            // 删除文章 B 后按 URL 同步：只把 B 复位为 0，其它 URL 残留行暂不受影响
            exec(conn, "DELETE FROM articles WHERE url = '$urlB'")
            syncUrl(conn, urlB)
            assertEquals(0, imported(conn, "kept-b"))
            assertEquals(1, imported(conn, "stub-a"))
            assertEquals(0, imported(conn, "existing-c"))
            assertEquals(1, imported(conn, "stale-d"))

            // 列表读取入口全表自愈：残留标记清零、有文章但标记为 0 的补齐为 1
            syncAll(conn)
            assertEquals(0, imported(conn, "stub-a"))
            assertEquals(0, imported(conn, "kept-b"))
            assertEquals(1, imported(conn, "existing-c"))
            assertEquals(0, imported(conn, "stale-d"))

            // 撤销删除恢复文章 B 后按 URL 同步：恢复为 1，其它行保持不变
            insertArticle(conn, urlB)
            syncUrl(conn, urlB)
            assertEquals(1, imported(conn, "kept-b"))
            assertEquals(0, imported(conn, "stub-a"))
            assertEquals(1, imported(conn, "existing-c"))

            // 再次删除文章 C 后按 URL 同步：复位为 0，其它行保持不变
            exec(conn, "DELETE FROM articles WHERE url = '$urlC'")
            syncUrl(conn, urlC)
            assertEquals(0, imported(conn, "existing-c"))
            assertEquals(1, imported(conn, "kept-b"))

            // 重复全表同步幂等、无数据丢失
            syncAll(conn)
            syncAll(conn)
            assertEquals(0, imported(conn, "stub-a"))
            assertEquals(1, imported(conn, "kept-b"))
            assertEquals(0, imported(conn, "existing-c"))
            assertEquals(0, imported(conn, "stale-d"))
            assertEquals(4, conn.createStatement().use { st ->
                st.executeQuery("SELECT COUNT(*) FROM recommendations").use { rs ->
                    rs.next()
                    rs.getInt(1)
                }
            })
        }
    }
}
