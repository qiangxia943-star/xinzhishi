package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

class DatabaseMigrationV6ToV7Test {
    private fun Connection.exec(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.rows(sql: String): List<Map<String, Any?>> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { result ->
                val columns = (1..result.metaData.columnCount).map { result.metaData.getColumnName(it) }
                buildList {
                    while (result.next()) {
                        add(columns.associateWith { result.getObject(it) })
                    }
                }
            }
        }

    private fun Connection.seedV6() {
        exec("PRAGMA foreign_keys = ON")
        // 沿用 v5 的六张旧表与索引，通过单独的 5→6 路径创建原版推荐表和预置源。
        val legacy = DatabaseSchema.createStatements().takeWhile {
            !it.startsWith("CREATE TABLE IF NOT EXISTS feed_sources")
        }
        for (sql in legacy + DatabaseSchema.upgradeStatements(5, 6)) exec(sql)
        assertEquals(13, rows("PRAGMA table_info(recommendations)").size)
        assertEquals(DatabaseSchema.DEFAULT_FEED_SOURCES.size, rows("SELECT * FROM feed_sources").size)
        exec("INSERT INTO folders VALUES (1, '未分类', 1700000000000, 0), (2, '科研', 1700000001000, 1)")
        for (i in 1..12) {
            exec(
                """INSERT INTO articles VALUES (
                    $i, 'https://example.org/article/$i', '文章 $i', '公众号 $i', 1700000000000 + $i,
                    '/covers/$i.jpg', '摘要 $i', '["电池"]', 1 + $i % 2, 1700000010000 + $i,
                    $i % 2, $i % 3 = 0, 1700000020000 + $i, 'pdf', '/files/$i.pdf', $i * 5, $i, 0, 1700000030000 + $i
                )""",
            )
        }
        exec("""INSERT INTO reading_aids VALUES (1, 2, '帮读', '["重点"]', '[]', '[]', '[{"q":"问题"}]', 123, 456)""")
        exec("""INSERT INTO summaries VALUES (1, 'monthly', 2026, NULL, 12, 12, 6, 4, '["电池"]', '月报', 123, 'fp')""")
        exec("INSERT INTO star_graph_cache VALUES (1, 1000, '[]', '[]')")
        exec("INSERT INTO timeline_cache VALUES (1, 2026, 12, 20, 12, 1000)")
        exec("INSERT INTO tag_weights VALUES ('电池', 2.75, 1700000000000)")
        exec("UPDATE feed_sources SET enabled=0, last_fetched_at=1234 WHERE type='arxiv'")
        exec(
            """INSERT INTO feed_sources VALUES
                (4, '我的订阅', 'rss', 'https://example.org/custom', 1, NULL, 111),
                (5, '已停用', 'atom', 'https://example.org/disabled', 0, 120, 112)""",
        )
        for (i in 1..5) {
            exec(
                """INSERT INTO recommendations VALUES (
                    $i, $i, 'ext-$i', 'Title $i', 'Description $i', 'https://example.org/rec/$i',
                    1700000000000 + $i, '["battery"]', 'AI 摘要 $i', $i % 2, $i % 3 = 0, $i = 2, 1700000050000 + $i
                )""",
            )
        }
        exec("PRAGMA user_version = 6")
    }

    // 与 SQLiteOpenHelper 一致，DDL 与版本号原子提交。重开时按实际库版本决定是否执行 ALTER。
    private fun Connection.upgradeToV7() {
        val old = rows("PRAGMA user_version").single().getValue("user_version") as Int
        autoCommit = false
        try {
            for (sql in DatabaseSchema.upgradeStatements(old, 7)) exec(sql)
            exec("PRAGMA user_version = 7")
            commit()
        } catch (failure: Throwable) {
            rollback()
            throw failure
        } finally {
            autoCommit = true
        }
    }

    // 固定历史 9 表集合（v7 时点），不随当前 ALL_TABLES 新增 v9 表而漂移
    private val historicalTables = listOf(
        "folders", "articles", "reading_aids", "summaries", "star_graph_cache",
        "timeline_cache", "feed_sources", "recommendations", "tag_weights",
    )

    private fun Connection.snapshot() = historicalTables.associateWith { table ->
        rows("SELECT * FROM $table ORDER BY rowid")
    }

    @Test
    fun migrationPreservesEveryFieldAndIsIdempotentOnReopen() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.seedV6()
            val before = db.snapshot()
            assertEquals(12, before.getValue("articles").size)
            assertEquals(DatabaseSchema.DEFAULT_FEED_SOURCES.size + 2, before.getValue("feed_sources").size)
            assertEquals(5, before.getValue("recommendations").size)
            db.upgradeToV7()

            val columns = db.rows("PRAGMA table_info(recommendations)").drop(13)
            assertEquals(listOf("title_zh", "summary_zh", "zh_kind", "lang"), columns.map { it["name"] })
            assertTrue(columns.all { it["type"] == "TEXT" })
            assertEquals(listOf(0, 0, 1, 0), columns.map { it["notnull"] })
            assertEquals(listOf(null, null, "'none'", null), columns.map { it["dflt_value"] })
            val defaults = mapOf("title_zh" to null, "summary_zh" to null, "zh_kind" to "none", "lang" to null)
            val after = db.snapshot()
            for ((table, rows) in before) {
                val actual = after.getValue(table)
                when (table) {
                    "recommendations" -> assertEquals(rows.map { it + defaults }, actual)
                    "feed_sources" -> {
                        assertEquals(rows, actual.take(rows.size))
                        assertTrue(actual.drop(rows.size).all { it["enabled"] == 1 })
                        assertEquals(DatabaseSchema.DEFAULT_ZH_FEED_SOURCES.map { it.url }, actual.drop(rows.size).map { it["url"] })
                    }
                    else -> assertEquals(table, rows, actual)
                }
            }
            assertTrue(db.rows("PRAGMA foreign_key_check").isEmpty())
            db.upgradeToV7()
            // 明确重放所有预置源的插入，验证 URL 冲突时不会覆盖已有状态。
            for (seed in DatabaseSchema.createStatements().filter { it.startsWith("INSERT OR IGNORE INTO feed_sources") }) {
                db.exec(seed)
            }
            val afterReplay = db.snapshot()
            for ((table, rows) in after) {
                when (table) {
                    "feed_sources" -> {
                        val actual = afterReplay.getValue(table)
                        assertEquals(rows, actual.take(rows.size))
                        val added = actual.drop(rows.size)
                        assertEquals(DatabaseSchema.V8_SEED_FEED_SOURCES.map { it.url }, added.map { it["url"] })
                    }
                    else -> assertEquals(table, rows, afterReplay.getValue(table))
                }
            }
            assertEquals(listOf(0, 0), db.rows("SELECT enabled FROM feed_sources WHERE id IN (1, 5)").map { it["enabled"] })
        }
    }
}
