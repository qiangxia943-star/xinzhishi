package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/**
 * 真实内存 SQLite（sqlite-jdbc）执行 DB v5 → v6 纯增量迁移：
 * - 旧 v5 库预置 19 篇文章（含阅读进度/本地原件/类型）、2 个文件夹、3 条 AI 帮读、
 *   2 条汇总、1 条星图缓存、2 条时间线缓存；
 * - 执行 DatabaseSchema.upgradeStatements(5, 6) 后旧数据 100% 保留；
 * - 3 张新表（feed_sources / recommendations / tag_weights）、索引（external_id 唯一）与
 *   3 个预置公开科研源就绪；重复执行幂等、不覆盖用户 enabled 状态。
 */
class DatabaseMigrationV5ToV6Test {
    private data class LegacyArticle(
        val id: Long,
        val url: String,
        val title: String,
        val account: String,
        val summary: String,
        val tags: String,
        val folderId: Long,
        val createdAt: Long,
        val isRead: Int,
        val isStarred: Int,
        val itemType: String,
        val localFilePath: String?,
        val progressPercent: Int,
        val progressPage: Int,
        val progressSeconds: Int,
        val lastReadAt: Long,
    )

    private val v5Schema = listOf(
        """
        CREATE TABLE folders (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name TEXT NOT NULL UNIQUE,
            created_at INTEGER NOT NULL,
            sort_order INTEGER NOT NULL DEFAULT 0
        )
        """.trimIndent(),
        """
        CREATE TABLE articles (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            url TEXT NOT NULL UNIQUE,
            title TEXT NOT NULL,
            account TEXT,
            publish_time INTEGER,
            cover_path TEXT,
            summary TEXT,
            tags TEXT NOT NULL DEFAULT '[]',
            folder_id INTEGER NOT NULL,
            created_at INTEGER NOT NULL,
            is_read INTEGER NOT NULL DEFAULT 0,
            is_starred INTEGER NOT NULL DEFAULT 0,
            read_at INTEGER,
            item_type TEXT NOT NULL DEFAULT 'article',
            local_file_path TEXT,
            progress_percent INTEGER NOT NULL DEFAULT 0,
            progress_page INTEGER NOT NULL DEFAULT 0,
            progress_seconds INTEGER NOT NULL DEFAULT 0,
            last_read_at INTEGER NOT NULL DEFAULT 0
        )
        """.trimIndent(),
        "CREATE INDEX idx_articles_folder ON articles(folder_id)",
        "CREATE INDEX idx_articles_created ON articles(created_at)",
        "CREATE INDEX idx_articles_read ON articles(is_read)",
        "CREATE INDEX idx_articles_starred ON articles(is_starred)",
        """
        CREATE TABLE reading_aids (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            article_id INTEGER NOT NULL UNIQUE,
            summary TEXT NOT NULL,
            key_points TEXT NOT NULL,
            quoted_insights TEXT NOT NULL,
            suggested_questions TEXT NOT NULL,
            qa_history TEXT NOT NULL DEFAULT '[]',
            generated_at INTEGER NOT NULL,
            expires_at INTEGER NOT NULL
        )
        """.trimIndent(),
        """
        CREATE TABLE summaries (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            summary_type TEXT NOT NULL,
            year INTEGER NOT NULL,
            week_of_year INTEGER,
            month INTEGER,
            article_count INTEGER NOT NULL,
            read_count INTEGER NOT NULL DEFAULT 0,
            starred_count INTEGER NOT NULL DEFAULT 0,
            hot_tags TEXT NOT NULL,
            generated_summary TEXT NOT NULL,
            generated_at INTEGER NOT NULL,
            content_fingerprint TEXT NOT NULL DEFAULT '',
            UNIQUE(summary_type, year, week_of_year, month)
        )
        """.trimIndent(),
        """
        CREATE TABLE star_graph_cache (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            generated_at INTEGER NOT NULL UNIQUE,
            nodes_json TEXT NOT NULL,
            edges_json TEXT NOT NULL
        )
        """.trimIndent(),
        """
        CREATE TABLE timeline_cache (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            year INTEGER NOT NULL,
            month INTEGER NOT NULL,
            day INTEGER NOT NULL,
            article_count INTEGER NOT NULL,
            cached_at INTEGER NOT NULL,
            UNIQUE(year, month, day)
        )
        """.trimIndent(),
        "CREATE INDEX idx_reading_aids_expires ON reading_aids(expires_at)",
        "CREATE INDEX idx_summaries_lookup ON summaries(summary_type, year, week_of_year, month)",
        "CREATE INDEX idx_timeline_cache_date ON timeline_cache(year, month, day DESC)",
    )

    private fun openMemory(): Connection {
        Class.forName("org.sqlite.JDBC")
        return DriverManager.getConnection("jdbc:sqlite::memory:")
    }

    private fun exec(conn: Connection, sql: String) {
        conn.createStatement().use { it.execute(sql) }
    }

    private fun queryLong(conn: Connection, sql: String): Long =
        conn.createStatement().use { st ->
            st.executeQuery(sql).use { rs ->
                assertTrue("查询没有返回行: $sql", rs.next())
                rs.getLong(1)
            }
        }

    private fun queryString(conn: Connection, sql: String): String? =
        conn.createStatement().use { st ->
            st.executeQuery(sql).use { rs -> if (rs.next()) rs.getString(1) else null }
        }

    private fun seedLegacyV5(conn: Connection): List<LegacyArticle> {
        for (sql in v5Schema) exec(conn, sql)
        exec(conn, "INSERT INTO folders (id, name, created_at, sort_order) VALUES (1, '未分类', 1700000000000, 0)")
        exec(conn, "INSERT INTO folders (id, name, created_at, sort_order) VALUES (2, '科研', 1700000001000, 1)")

        val articles = ArrayList<LegacyArticle>()
        conn.prepareStatement(
            "INSERT INTO articles (id, url, title, account, publish_time, cover_path, summary, tags, folder_id, " +
                "created_at, is_read, is_starred, read_at, item_type, local_file_path, progress_percent, " +
                "progress_page, progress_seconds, last_read_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        ).use { ps ->
            for (i in 1..19) {
                val folderId = if (i % 3 == 0) 2L else 1L
                val itemType = when {
                    i % 5 == 0 -> "pdf"
                    i % 7 == 0 -> "word"
                    i % 9 == 0 -> "video"
                    else -> "article"
                }
                val localPath = when (itemType) {
                    "pdf" -> "/data/user/0/com.xinzhishi.app/files/documents/paper_$i.pdf"
                    "word" -> "/data/user/0/com.xinzhishi.app/files/documents/note_$i.docx"
                    else -> null
                }
                val tags = "[\"锂硫电池\",\"电化学\",\"tag$i\"]"
                val isRead = if (i % 2 == 0) 1 else 0
                val isStarred = if (i % 4 == 0) 1 else 0
                val progressPercent = (i * 5).coerceAtMost(100)
                val progressPage = if (itemType == "pdf") i % 9 + 1 else 0
                val progressSeconds = if (itemType == "video") i * 60 else 0
                val created = 1700000100000L + i * 1000L
                val lastRead = if (isRead == 1) 1700000200000L + i * 500L else 0L
                val article = LegacyArticle(
                    id = i.toLong(),
                    url = "https://mp.weixin.qq.com/s/article-$i",
                    title = "旧文章 $i",
                    account = "科研公众号 $i",
                    summary = "旧摘要 $i",
                    tags = tags,
                    folderId = folderId,
                    createdAt = created,
                    isRead = isRead,
                    isStarred = isStarred,
                    itemType = itemType,
                    localFilePath = localPath,
                    progressPercent = progressPercent,
                    progressPage = progressPage,
                    progressSeconds = progressSeconds,
                    lastReadAt = lastRead,
                )
                ps.setLong(1, article.id)
                ps.setString(2, article.url)
                ps.setString(3, article.title)
                ps.setString(4, article.account)
                ps.setLong(5, 1700000000000L + i * 100L)
                ps.setString(6, if (i % 2 == 0) "/covers/$i.jpg" else null)
                ps.setString(7, article.summary)
                ps.setString(8, article.tags)
                ps.setLong(9, article.folderId)
                ps.setLong(10, article.createdAt)
                ps.setInt(11, article.isRead)
                ps.setInt(12, article.isStarred)
                if (isRead == 1) ps.setLong(13, 1700000300000L + i) else ps.setNull(13, java.sql.Types.INTEGER)
                ps.setString(14, article.itemType)
                ps.setString(15, article.localFilePath)
                ps.setInt(16, article.progressPercent)
                ps.setInt(17, article.progressPage)
                ps.setInt(18, article.progressSeconds)
                ps.setLong(19, article.lastReadAt)
                ps.executeUpdate()
                articles.add(article)
            }
        }

        for (i in 1..3) {
            conn.prepareStatement(
                "INSERT INTO reading_aids (article_id, summary, key_points, quoted_insights, suggested_questions, " +
                    "qa_history, generated_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            ).use { ps ->
                ps.setLong(1, i.toLong())
                ps.setString(2, "AI 帮读摘要 $i")
                ps.setString(3, "[\"要点 A$i\",\"要点 B$i\"]")
                ps.setString(4, "[\"金句 $i\"]")
                ps.setString(5, "[\"问题 $i\"]")
                ps.setString(6, "[{\"q\":\"问$i\",\"a\":\"答$i\"}]")
                ps.setLong(7, 1700000400000L + i)
                ps.setLong(8, 1700600000000L + i)
                ps.executeUpdate()
            }
        }
        exec(
            conn,
            "INSERT INTO summaries (summary_type, year, week_of_year, month, article_count, read_count, starred_count, " +
                "hot_tags, generated_summary, generated_at, content_fingerprint) " +
                "VALUES ('weekly', 2026, 51, NULL, 19, 9, 4, '[\"锂硫电池\"]', '周报内容', 1700000500000, 'fp-week')",
        )
        exec(
            conn,
            "INSERT INTO summaries (summary_type, year, week_of_year, month, article_count, read_count, starred_count, " +
                "hot_tags, generated_summary, generated_at, content_fingerprint) " +
                "VALUES ('monthly', 2026, NULL, 12, 19, 9, 4, '[\"电化学\"]', '月报内容', 1700000501000, 'fp-month')",
        )
        exec(conn, "INSERT INTO star_graph_cache (generated_at, nodes_json, edges_json) VALUES (1700000600000, '{\"nodes\":[]}', '{\"edges\":[]}')")
        exec(conn, "INSERT INTO timeline_cache (year, month, day, article_count, cached_at) VALUES (2026, 12, 20, 19, 1700000700000)")
        exec(conn, "INSERT INTO timeline_cache (year, month, day, article_count, cached_at) VALUES (2026, 12, 19, 5, 1700000701000)")
        return articles
    }

    @Test
    fun migrationV5ToV6PreservesAllLegacyDataAndCreatesRecommendationSchema() {
        openMemory().use { conn ->
            val legacyArticles = seedLegacyV5(conn)
            assertEquals(19, queryLong(conn, "SELECT COUNT(*) FROM articles").toInt())

            val statements = DatabaseSchema.upgradeStatements(5, 6)
            assertTrue(statements.isNotEmpty())
            for (sql in statements) exec(conn, sql)

            // ---- 1) 旧表数据 100% 保留 ----
            assertEquals(19, queryLong(conn, "SELECT COUNT(*) FROM articles").toInt())
            assertEquals(2, queryLong(conn, "SELECT COUNT(*) FROM folders").toInt())
            assertEquals(3, queryLong(conn, "SELECT COUNT(*) FROM reading_aids").toInt())
            assertEquals(2, queryLong(conn, "SELECT COUNT(*) FROM summaries").toInt())
            assertEquals(1, queryLong(conn, "SELECT COUNT(*) FROM star_graph_cache").toInt())
            assertEquals(2, queryLong(conn, "SELECT COUNT(*) FROM timeline_cache").toInt())

            conn.createStatement().use { st ->
                st.executeQuery(
                    "SELECT id, url, title, account, summary, tags, folder_id, created_at, is_read, is_starred, " +
                        "item_type, local_file_path, progress_percent, progress_page, progress_seconds, last_read_at " +
                        "FROM articles ORDER BY id ASC",
                ).use { rs ->
                    var index = 0
                    while (rs.next()) {
                        val expected = legacyArticles[index]
                        assertEquals(expected.id, rs.getLong(1))
                        assertEquals(expected.url, rs.getString(2))
                        assertEquals(expected.title, rs.getString(3))
                        assertEquals(expected.account, rs.getString(4))
                        assertEquals(expected.summary, rs.getString(5))
                        assertEquals(expected.tags, rs.getString(6))
                        assertEquals(expected.folderId, rs.getLong(7))
                        assertEquals(expected.createdAt, rs.getLong(8))
                        assertEquals(expected.isRead, rs.getInt(9))
                        assertEquals(expected.isStarred, rs.getInt(10))
                        assertEquals(expected.itemType, rs.getString(11))
                        assertEquals(expected.localFilePath, rs.getString(12))
                        assertEquals(expected.progressPercent, rs.getInt(13))
                        assertEquals(expected.progressPage, rs.getInt(14))
                        assertEquals(expected.progressSeconds, rs.getInt(15))
                        assertEquals(expected.lastReadAt, rs.getLong(16))
                        index++
                    }
                    assertEquals(19, index)
                }
            }
            // 帮读/汇总内容原样保留
            assertEquals(
                "AI 帮读摘要 1",
                queryString(conn, "SELECT summary FROM reading_aids WHERE article_id = 1"),
            )
            assertEquals(
                "[{\"q\":\"问1\",\"a\":\"答1\"}]",
                queryString(conn, "SELECT qa_history FROM reading_aids WHERE article_id = 1"),
            )
            assertEquals("周报内容", queryString(conn, "SELECT generated_summary FROM summaries WHERE summary_type='weekly'"))
            assertEquals("fp-month", queryString(conn, "SELECT content_fingerprint FROM summaries WHERE summary_type='monthly'"))

            // ---- 2) 3 张新表与完整列 ----
            val expectedColumns = linkedMapOf(
                "feed_sources" to listOf("id", "name", "type", "url", "enabled", "last_fetched_at", "created_at"),
                "recommendations" to listOf(
                    "id", "source_id", "external_id", "title", "description", "url", "published_at",
                    "match_tags", "ai_summary", "is_read", "is_starred", "imported_to_library", "created_at",
                ),
                "tag_weights" to listOf("tag_name", "weight", "last_used_at"),
            )
            for ((table, expected) in expectedColumns) {
                val columns = ArrayList<String>()
                conn.createStatement().use { st ->
                    st.executeQuery("PRAGMA table_info($table)").use { rs ->
                        while (rs.next()) columns.add(rs.getString(2))
                    }
                }
                assertEquals("表 $table 列不匹配", expected, columns)
            }

            // ---- 3) 索引：external_id UNIQUE 索引与查询索引 ----
            val indexes = HashMap<String, Boolean>()
            conn.createStatement().use { st ->
                st.executeQuery("PRAGMA index_list(recommendations)").use { rs ->
                    while (rs.next()) indexes[rs.getString(2)] = rs.getInt(3) == 1
                }
            }
            assertEquals(true, indexes["idx_recommendations_external"])
            assertEquals(false, indexes["idx_recommendations_source"])
            assertEquals(false, indexes["idx_recommendations_is_read"])

            // ---- 4) 3 个预置公开合法科研源：arXiv/OpenAlex 默认开启；Crossref 实验性默认关闭 ----
            val sources = ArrayList<Triple<String, String, String>>()
            val enabledFlags = ArrayList<Int>()
            conn.createStatement().use { st ->
                st.executeQuery("SELECT name, type, url, enabled, last_fetched_at, created_at FROM feed_sources ORDER BY id ASC").use { rs ->
                    while (rs.next()) {
                        assertNull("预置源尚未刷新时 last_fetched_at 应为 NULL", rs.getObject(5))
                        assertTrue("预置源 created_at 应为正时间戳", rs.getLong(6) > 0L)
                        sources.add(Triple(rs.getString(1), rs.getString(2), rs.getString(3)))
                        enabledFlags.add(rs.getInt(4))
                    }
                }
            }
            assertEquals(
                listOf(
                    Triple("arXiv", "arxiv", "https://export.arxiv.org/api/query"),
                    Triple("OpenAlex", "openalex", "https://api.openalex.org/works"),
                    Triple("Crossref", "crossref", "https://api.crossref.org/works"),
                ),
                sources,
            )
            assertEquals(listOf(1, 1, 0), enabledFlags)

            // ---- 5) recommendations 外键与 external_id 唯一去重 ----
            exec(
                conn,
                "INSERT INTO recommendations (source_id, external_id, title, description, url, published_at, match_tags, " +
                    "ai_summary, is_read, is_starred, imported_to_library, created_at) " +
                    "VALUES (1, 'ext-1', 'Tile', 'Desc', 'https://example.com/1', 1700000000000, '[\"battery\"]', NULL, 0, 0, 0, 1700000000000)",
            )
            exec(
                conn,
                "INSERT OR IGNORE INTO recommendations (source_id, external_id, title, description, url, published_at, " +
                    "match_tags, ai_summary, is_read, is_starred, imported_to_library, created_at) " +
                    "VALUES (1, 'ext-1', 'Dup', 'Desc', 'https://example.com/2', NULL, '[]', NULL, 0, 0, 0, 1700000000000)",
            )
            assertEquals(1, queryLong(conn, "SELECT COUNT(*) FROM recommendations WHERE external_id = 'ext-1'").toInt())
            try {
                exec(
                    conn,
                    "INSERT INTO recommendations (source_id, external_id, title, description, url, published_at, match_tags, " +
                        "ai_summary, is_read, is_starred, imported_to_library, created_at) " +
                        "VALUES (1, 'ext-1', 'Dup2', 'Desc', 'https://example.com/3', NULL, '[]', NULL, 0, 0, 0, 1700000000000)",
                )
                fail("external_id 唯一索引必须拒绝重复插入")
            } catch (_: Exception) {
            }

            // ---- 6) 重复执行迁移幂等，不覆盖用户已修改的 enabled 状态、不重复预置源 ----
            exec(conn, "UPDATE feed_sources SET enabled = 0 WHERE type = 'arxiv'")
            for (sql in statements) exec(conn, sql)
            assertEquals(3, queryLong(conn, "SELECT COUNT(*) FROM feed_sources").toInt())
            assertEquals(0, queryLong(conn, "SELECT enabled FROM feed_sources WHERE type = 'arxiv'").toInt())
            assertEquals(1, queryLong(conn, "SELECT enabled FROM feed_sources WHERE type = 'openalex'").toInt())
            assertEquals(19, queryLong(conn, "SELECT COUNT(*) FROM articles").toInt())
            assertEquals(1, queryLong(conn, "SELECT COUNT(*) FROM recommendations").toInt())
        }
    }

    @Test
    fun freshV7CreateStatementsExecuteAndSeedPresetsIdempotently() {
        openMemory().use { conn ->
            val expected = DatabaseSchema.DEFAULT_FEED_SOURCES.size +
                DatabaseSchema.DEFAULT_ZH_FEED_SOURCES.size +
                DatabaseSchema.V8_SEED_FEED_SOURCES.size
            for (sql in DatabaseSchema.createStatements()) exec(conn, sql)
            assertEquals(expected, queryLong(conn, "SELECT COUNT(*) FROM feed_sources").toInt())
            assertEquals(0, queryLong(conn, "SELECT COUNT(*) FROM articles").toInt())
            assertEquals(0, queryLong(conn, "SELECT COUNT(*) FROM recommendations").toInt())
            assertEquals(0, queryLong(conn, "SELECT COUNT(*) FROM tag_weights").toInt())
            assertNotNull(queryString(conn, "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'tag_weights'"))

            // 对已是 v6 的库再次执行 v5→v6 迁移语句也必须幂等
            for (sql in DatabaseSchema.upgradeStatements(5, 6)) exec(conn, sql)
            assertEquals(expected, queryLong(conn, "SELECT COUNT(*) FROM feed_sources").toInt())
            assertEquals(
                expected,
                queryLong(conn, "SELECT COUNT(DISTINCT url) FROM feed_sources").toInt(),
            )
        }
    }
}
