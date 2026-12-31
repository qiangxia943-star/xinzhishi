package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/**
 * DB v8 → v9 及 v1..v8 → v9 纯增量迁移（真 sqlite-jdbc，显式 PRAGMA foreign_keys=ON）：
 * 新表/索引/外键、旧 9 表逐字段保留、不重播推荐源、级联删除、逐级升级、全新安装与重开幂等。
 */
class DatabaseMigrationV8ToV9Test {
    private val oldTables = listOf(
        "folders", "articles", "reading_aids", "summaries", "star_graph_cache",
        "timeline_cache", "feed_sources", "recommendations", "tag_weights",
    )

    private fun Connection.exec(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.rows(sql: String): List<Map<String, Any?>> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { result ->
                val columns = (1..result.metaData.columnCount).map { result.metaData.getColumnName(it) }
                buildList {
                    while (result.next()) add(columns.associateWith { result.getObject(it) })
                }
            }
        }

    private fun sqlLiteral(v: Any?): String = when (v) {
        null -> "NULL"
        is Number -> v.toString()
        is Boolean -> if (v) "1" else "0"
        else -> "'" + v.toString().replace("'", "''") + "'"
    }

    private fun Connection.insert(table: String, values: Map<String, Any?>) {
        val cols = values.keys.joinToString(", ")
        val vals = values.values.joinToString(", ") { sqlLiteral(it) }
        exec("INSERT INTO $table ($cols) VALUES ($vals)")
    }

    private fun createBaseV1(conn: Connection) {
        conn.exec(
            """
            CREATE TABLE folders (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE,
                created_at INTEGER NOT NULL,
                sort_order INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        conn.exec(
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
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    /** 构建真实历史版本的 schema（v3 的 summaries 无 content_fingerprint，v6/v7/v8 列结构各自对应）。 */
    private fun Connection.createSchemaAt(version: Int) {
        exec("PRAGMA foreign_keys = ON")
        createBaseV1(this)
        if (version >= 2) {
            for (sql in DatabaseSchema.upgradeStatements(1, version)) exec(sql)
        }
        exec("PRAGMA user_version = $version")
    }

    private fun Connection.tableColumns(table: String): Set<String> =
        rows("PRAGMA table_info($table)").map { it["name"] as String }.toSet()

    private fun Connection.seedData(version: Int) {
        insert("folders", mapOf("id" to 1, "name" to "未分类", "created_at" to 1700000000000L, "sort_order" to 0))
        insert("folders", mapOf("id" to 2, "name" to "科研", "created_at" to 1700000001000L, "sort_order" to 1))
        val articleCols = tableColumns("articles")
        for (i in 1..3) {
            val values = linkedMapOf<String, Any?>(
                "id" to i,
                "url" to "https://mp.weixin.qq.com/s/preserve-$i",
                "title" to "旧文章 $i",
                "account" to "旧公众号 $i",
                "publish_time" to 1700000000000L + i,
                "cover_path" to "/covers/$i.jpg",
                "summary" to "旧摘要 $i",
                "tags" to "[\"电池\",\"旧标签\"]",
                "folder_id" to (if (i == 2) 2 else 1),
                "created_at" to 1700000010000L + i,
            )
            if ("is_read" in articleCols) {
                values["is_read"] = i % 2
                values["is_starred"] = if (i == 3) 1 else 0
                values["read_at"] = 1700000020000L + i
            }
            if ("item_type" in articleCols) {
                values["item_type"] = if (i == 2) "pdf" else "article"
                values["local_file_path"] = if (i == 2) "/files/$i.pdf" else null
                values["progress_percent"] = i * 10
                values["progress_page"] = i
                values["progress_seconds"] = 0
                values["last_read_at"] = 1700000030000L + i
            }
            insert("articles", values)
        }
        if (version >= 3) {
            insert(
                "reading_aids",
                mapOf(
                    "id" to 1, "article_id" to 1, "summary" to "帮读摘要", "key_points" to "[\"重点\"]",
                    "quoted_insights" to "[]", "suggested_questions" to "[]", "qa_history" to "[]",
                    "generated_at" to 123L, "expires_at" to 456L,
                ),
            )
            val summaryCols = tableColumns("summaries")
            val sValues = linkedMapOf<String, Any?>(
                "id" to 1, "summary_type" to "monthly", "year" to 2026, "week_of_year" to null,
                "month" to 12, "article_count" to 3, "read_count" to 2, "starred_count" to 1,
                "hot_tags" to "[\"电池\"]", "generated_summary" to "月报", "generated_at" to 123L,
            )
            if ("content_fingerprint" in summaryCols) sValues["content_fingerprint"] = "fp-old"
            insert("summaries", sValues)
            insert("star_graph_cache", mapOf("id" to 1, "generated_at" to 1000L, "nodes_json" to "[]", "edges_json" to "[]"))
            insert("timeline_cache", mapOf("id" to 1, "year" to 2026, "month" to 12, "day" to 20, "article_count" to 3, "cached_at" to 1000L))
        }
        if (version >= 5) {
            // ensure one old PDF progress row remains meaningful
            exec("UPDATE articles SET progress_percent = 55, progress_page = 3 WHERE id = 2")
        }
        if (version >= 6) {
            insert("tag_weights", mapOf("tag_name" to "电池", "weight" to 2.75, "last_used_at" to 1700000000000L))
            exec("UPDATE feed_sources SET enabled = 0, last_fetched_at = 1234 WHERE type = 'arxiv'")
            val feedCols = tableColumns("feed_sources")
            val feed = linkedMapOf<String, Any?>(
                "id" to 50, "name" to "我的订阅", "type" to "rss", "url" to "https://example.org/custom",
                "enabled" to 1, "last_fetched_at" to null, "created_at" to 111L,
            )
            if ("last_attempt_at" in feedCols) feed["last_attempt_at"] = 222L
            if ("last_error" in feedCols) feed["last_error"] = "network|旧错误"
            insert("feed_sources", feed)
            val recCols = tableColumns("recommendations")
            for (i in 1..2) {
                val rec = linkedMapOf<String, Any?>(
                    "id" to i, "source_id" to 1, "external_id" to "ext-$i", "title" to "旧论文 $i",
                    "description" to "旧描述 $i", "url" to "https://example.org/rec/$i",
                    "published_at" to 1700000000000L + i, "match_tags" to "[\"battery\"]",
                    "ai_summary" to "旧 AI 摘要 $i", "is_read" to (i % 2), "is_starred" to 0,
                    "imported_to_library" to 0, "created_at" to 1700000050000L + i,
                )
                if ("title_zh" in recCols) {
                    rec["title_zh"] = "旧译题 $i"
                    rec["summary_zh"] = null
                    rec["zh_kind"] = "'none'".trim('\'')
                    rec["lang"] = "en"
                }
                if ("brief_content" in recCols) {
                    rec["brief_content"] = "旧要点 $i"
                    rec["brief_purpose"] = null
                    rec["brief_kind"] = "rule"
                    rec["brief_version"] = 1
                    rec["brief_attempts"] = 0
                }
                insert("recommendations", rec)
            }
        }
    }

    private fun Connection.snapshotExistingOldTables(): Map<String, List<Map<String, Any?>>> {
        val existing = rows("SELECT name FROM sqlite_master WHERE type='table'").map { it["name"] as String }.toSet()
        return oldTables.filter { it in existing }.associateWith { rows("SELECT * FROM $it ORDER BY rowid") }
    }

    private fun Connection.migrateTo9(): List<String> {
        val old = rows("PRAGMA user_version").single().getValue("user_version") as Int
        val statements = DatabaseSchema.upgradeStatements(old, 9)
        assertTrue("old=$old -> 9 should emit statements", statements.isNotEmpty())
        for (sql in statements) {
            val low = sql.lowercase()
            for (bad in listOf("drop ", "delete from", "update ", "truncate ", "rename ", "replace into")) {
                assertFalse("destructive migration SQL for old=$old: $sql", low.contains(bad))
            }
        }
        autoCommit = false
        try {
            for (sql in statements) exec(sql)
            exec("PRAGMA user_version = 9")
            commit()
        } catch (failure: Throwable) {
            rollback()
            throw failure
        } finally {
            autoCommit = true
        }
        return statements
    }

    private fun assertV9Schema(db: Connection) {
        assertEquals(9, db.rows("PRAGMA user_version").single().getValue("user_version") as Int)
        assertEquals("ok", db.rows("PRAGMA integrity_check").single().values.first())
        assertTrue(db.rows("PRAGMA foreign_key_check").isEmpty())
        val annCols = db.rows("PRAGMA table_info(annotations)").map { Triple(it["name"], it["type"], it["notnull"]) }
        assertEquals(
            listOf(
                "id", "uuid", "article_id", "quote", "prefix", "suffix", "start_offset", "end_offset",
                "block_index", "content_hash", "text_rule_version", "color", "note", "revision",
                "created_at", "updated_at",
            ),
            annCols.map { it.first },
        )
        assertEquals("INTEGER", annCols.first { it.first == "id" }.second)
        assertEquals("TEXT", annCols.first { it.first == "quote" }.second)
        assertEquals("TEXT", annCols.first { it.first == "color" }.second)
        val snapCols = db.rows("PRAGMA table_info(article_snapshots)").map { it["name"] }
        assertEquals(
            listOf("article_id", "file_path", "content_hash", "text_rule_version", "saved_at", "byte_size"),
            snapCols,
        )
        val annIndexes = db.rows("PRAGMA index_list(annotations)").map { it["name"] as String }
        assertTrue(annIndexes.contains("idx_annotations_article_pos"))
        assertTrue(annIndexes.contains("idx_annotations_article_created"))
        assertFalse(annIndexes.contains("idx_annotations_uuid"))
        val annFk = db.rows("PRAGMA foreign_key_list(annotations)").single()
        assertEquals("articles", annFk["table"])
        assertEquals("article_id", annFk["from"])
        assertEquals("id", annFk["to"])
        assertEquals("CASCADE", annFk["on_delete"])
        val snapFk = db.rows("PRAGMA foreign_key_list(article_snapshots)").single()
        assertEquals("articles", snapFk["table"])
        assertEquals("CASCADE", snapFk["on_delete"])
    }

    @Test
    fun directUpgradeFromEveryOldVersionPreservesAllOldRowsAndDoesNotReseedSources() {
        for (old in 1..8) {
            DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
                db.createSchemaAt(old)
                db.seedData(old)
                val before = db.snapshotExistingOldTables()
                val statements = db.migrateTo9()
                assertV9Schema(db)
                val after = db.snapshotExistingOldTables()
                for ((table, rows) in before) {
                    val afterRows = after.getValue(table)
                    if (table == "feed_sources") {
                        // v6/v7 直升 v9 会按历史增量补入 v7/v8 新增内置源（仅追加新 URL），旧行必须原样位于前部
                        assertTrue("old=$old feed_sources lost old rows", afterRows.size >= rows.size)
                    } else {
                        assertEquals("old=$old table=$table row count changed", rows.size, afterRows.size)
                    }
                    for (idx in rows.indices) {
                        val beforeRow = rows[idx]
                        val afterRow = afterRows[idx]
                        for ((col, value) in beforeRow) {
                            assertEquals("old=$old table=$table row=$idx column=$col changed", value, afterRow[col])
                        }
                    }
                }
                assertEquals("old=$old annotations should start empty", 0, db.rows("SELECT COUNT(*) AS c FROM annotations").single()["c"])
                assertEquals("old=$old snapshots should start empty", 0, db.rows("SELECT COUNT(*) AS c FROM article_snapshots").single()["c"])
                // v8→v9 只创建 2 表 + 2 索引，绝不重播任何推荐源
                if (old == 8) {
                    assertEquals(4, statements.size)
                    assertTrue(statements.all { it.lowercase().startsWith("create ") })
                    val seedCount = db.rows("SELECT COUNT(*) AS c FROM feed_sources").single()["c"] as Int
                    assertEquals(DatabaseSchema.DEFAULT_FEED_SOURCES.size + DatabaseSchema.DEFAULT_ZH_FEED_SOURCES.size +
                        DatabaseSchema.V8_SEED_FEED_SOURCES.size + 1, seedCount)
                }
                // 重开幂等：v9→v9 空语句且数据不变
                assertTrue(DatabaseSchema.upgradeStatements(9, 9).isEmpty())
                val again = db.snapshotExistingOldTables()
                assertEquals(after, again)
            }
        }
    }

    @Test
    fun incrementalUpgradeStepByStepFromV1ToV9CreatesNoDuplicateColumns() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createSchemaAt(1)
            val articleCols = db.tableColumns("articles")
            db.insert(
                "folders",
                mapOf("id" to 1, "name" to "未分类", "created_at" to 1700000000000L, "sort_order" to 0),
            )
            val values = linkedMapOf<String, Any?>(
                "id" to 1, "url" to "https://mp.weixin.qq.com/s/step", "title" to "逐级文章",
                "account" to "号", "publish_time" to 1700000000000L, "cover_path" to null,
                "summary" to "摘要", "tags" to "[]", "folder_id" to 1, "created_at" to 1700000010000L,
            )
            assertTrue("v1 article columns", "is_read" !in articleCols)
            db.insert("articles", values)
            for (v in 1..8) {
                val stmts = DatabaseSchema.upgradeStatements(v, v + 1)
                assertTrue("v$v→${v + 1} empty", stmts.isNotEmpty())
                for (sql in stmts) db.exec(sql)
                db.exec("PRAGMA user_version = ${v + 1}")
            }
            assertV9Schema(db)
            // 每张历史表列名均不重复、v5 新增列保留默认值
            for (table in listOf("articles", "summaries", "feed_sources", "recommendations")) {
                val cols = db.rows("PRAGMA table_info($table)").map { it["name"] as String }
                assertEquals("$table duplicate columns", cols.size, cols.distinct().size)
            }
            val art = db.rows("SELECT * FROM articles WHERE id = 1").single()
            assertEquals("逐级文章", art["title"])
            assertEquals("article", art["item_type"])
            assertEquals("ok", db.rows("PRAGMA integrity_check").single().values.first())
            assertTrue(db.rows("PRAGMA foreign_key_check").isEmpty())
        }
    }

    @Test
    fun freshInstallCreatesCompleteV9AndReopenIsIdempotent() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.exec("PRAGMA foreign_keys = ON")
            for (sql in DatabaseSchema.createStatements()) db.exec(sql)
            db.exec("PRAGMA user_version = 9")
            assertV9Schema(db)
            // 重复执行 createStatements 幂等（IF NOT EXISTS / INSERT OR IGNORE）
            val before = db.snapshotExistingOldTables()
            for (sql in DatabaseSchema.createStatements()) db.exec(sql)
            val after = db.snapshotExistingOldTables()
            for ((table, rows) in before) {
                if (table == "feed_sources") {
                    assertEquals(rows.size, after.getValue(table).size)
                } else {
                    assertEquals(rows, after.getValue(table))
                }
            }
            assertV9Schema(db)
        }
    }

    @Test
    fun deletingArticleCascadesAnnotationsAndSnapshotRows() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createSchemaAt(8)
            db.seedData(8)
            db.migrateTo9()
            db.exec("PRAGMA foreign_keys = ON")
            db.insert(
                "annotations",
                mapOf(
                    "uuid" to "u-cascade", "article_id" to 1, "quote" to "共同引文", "prefix" to "",
                    "suffix" to "", "start_offset" to 0, "end_offset" to 4, "block_index" to 0,
                    "content_hash" to "hash", "text_rule_version" to 1, "color" to "yellow",
                    "note" to "批注", "revision" to 1, "created_at" to 1L, "updated_at" to 1L,
                ),
            )
            db.insert(
                "article_snapshots",
                mapOf(
                    "article_id" to 1, "file_path" to "/tmp/a.html", "content_hash" to "hash",
                    "text_rule_version" to 1, "saved_at" to 1L, "byte_size" to 10L,
                ),
            )
            assertEquals(1, db.rows("SELECT COUNT(*) AS c FROM annotations").single()["c"])
            db.exec("DELETE FROM articles WHERE id = 1")
            assertEquals(0, db.rows("SELECT COUNT(*) AS c FROM annotations").single()["c"])
            assertEquals(0, db.rows("SELECT COUNT(*) AS c FROM article_snapshots").single()["c"])
            assertTrue(db.rows("PRAGMA foreign_key_check").isEmpty())
        }
    }
}
