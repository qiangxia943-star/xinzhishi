package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/**
 * 真实 sqlite-jdbc 执行 DB v7 → v8 及 v1..v7 → v8 全路径纯增量迁移：
 * - 旧表数据逐行保留（含旧 ai_summary、已读/星标/导入、进度/封面、自建源/停用源）；
 * - feed_sources +2 列、recommendations +8 列 + dedupe 索引、新增 arXiv 化学与材料源；
 * - v7→v8 不重插 v6/v7 预置源、不改旧源 enabled；语句不含 DROP/DELETE/UPDATE；重开幂等。
 */
class DatabaseMigrationV7ToV8Test {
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

    private fun Connection.createV1Base() {
        exec(
            """
            CREATE TABLE folders (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE,
                created_at INTEGER NOT NULL,
                sort_order INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        exec(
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
        exec("INSERT INTO folders VALUES (1, '未分类', 1700000000000, 0), (2, '科研', 1700000001000, 1)")
        exec(
            """INSERT INTO articles (id, url, title, account, publish_time, cover_path, summary, tags, folder_id, created_at)
               VALUES (1, 'https://example.org/article/1', '旧文章一', '公众号', 1700000000000, '/covers/1.jpg',
                       '旧摘要一', '["电池","电化学"]', 2, 1700000010000)""",
        )
    }

    private fun Connection.createLegacySchemaTo(version: Int) {
        createV1Base()
        if (version > 1) {
            for (sql in DatabaseSchema.upgradeStatements(1, version)) exec(sql)
        }
        if (version == 3) {
            // 真实 v3 库的 summaries 尚无 v4 content_fingerprint 列（历史版本结构）；
            // 当前 createStatements 会直接带指纹列，这里还原 v3 原貌以验证 3→8 的 V4 ALTER。
            exec("DROP TABLE summaries")
            exec(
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
                    UNIQUE(summary_type, year, week_of_year, month)
                )
                """.trimIndent(),
            )
        }
    }

    private fun Connection.buildV7Fixture() {
        createV1Base()
        for (sql in DatabaseSchema.upgradeStatements(1, 7)) exec(sql)
        // 旧 v7 数据：12 篇文章、帮读、汇总、缓存、标签权重
        for (i in 2..12) {
            exec(
                """INSERT INTO articles (id, url, title, account, publish_time, cover_path, summary, tags,
                        folder_id, created_at, is_read, is_starred, read_at, item_type, local_file_path,
                        progress_percent, progress_page, progress_seconds, last_read_at)
                   VALUES ($i, 'https://example.org/article/$i', '文章 $i', '公众号 $i', 1700000000000 + $i,
                        '/covers/$i.jpg', '摘要 $i', '["电池"]', ${1 + i % 2}, 1700000010000 + $i,
                        ${i % 2}, ${if (i % 3 == 0) 1 else 0}, 1700000020000 + $i, 'pdf', '/files/$i.pdf',
                        ${i * 5}, $i, 0, 1700000030000 + $i)""",
            )
        }
        exec("INSERT INTO reading_aids VALUES (1, 1, '帮读', '[\"重点\"]', '[]', '[]', '[{\"q\":\"问题\"}]', 123, 456)")
        exec("INSERT INTO summaries VALUES (1, 'monthly', 2026, NULL, 12, 12, 6, 4, '[\"电池\"]', '月报', 123, 'fp')")
        exec("INSERT INTO star_graph_cache VALUES (1, 1000, '[]', '[]')")
        exec("INSERT INTO timeline_cache VALUES (1, 2026, 12, 20, 12, 1000)")
        exec("INSERT INTO tag_weights VALUES ('电池', 2.75, 1700000000000)")
        // 旧源：停用 arXiv、用户手动开启 Crossref、删除少数派、自建源 + 停用源
        exec("UPDATE feed_sources SET enabled=0, last_fetched_at=1234 WHERE type='arxiv'")
        exec("UPDATE feed_sources SET enabled=1, last_fetched_at=777 WHERE type='crossref'")
        exec("DELETE FROM feed_sources WHERE url='https://sspai.com/feed'")
        exec(
            """INSERT INTO feed_sources (name, type, url, enabled, last_fetched_at, created_at) VALUES
                ('我的订阅', 'rss', 'https://example.org/custom', 1, NULL, 111),
                ('已停用', 'atom', 'https://example.org/disabled', 0, 120, 112)""",
        )
        // 旧 v7 推荐 20 条（17 列）：含旧 ai_summary、旧 AI 译题、已读/星标/已导入
        val aiText = "旧 AI 摘要：该研究探讨锂硫电池反应机理。"
        for (i in 1..20) {
            val aiSummary = if (i == 1) "'$aiText'" else "NULL"
            val zhKind = when {
                i == 2 -> "'ai'"
                i % 2 == 0 -> "'rule'"
                else -> "'none'"
            }
            val titleZh = if (i == 2) "'AI 译题：锂硫电池研究'" else if (i % 2 == 0) "'导读：锂硫电池（英文论文）'" else "NULL"
            val summaryZh = if (i % 2 == 0) "'arXiv · 2026-12-20 · 命中：锂硫电池 · 数值：1280 mAh g-1'" else "NULL"
            exec(
                """INSERT INTO recommendations (id, source_id, external_id, title, description, url, published_at,
                        match_tags, ai_summary, is_read, is_starred, imported_to_library, created_at,
                        title_zh, summary_zh, zh_kind, lang)
                   VALUES ($i, 1, 'ext-$i', 'Old paper $i', 'Old description $i', 'https://example.org/rec/$i',
                        1700000000000 + $i, '["battery"]', $aiSummary, ${i % 2}, ${if (i % 3 == 0) 1 else 0},
                        ${if (i == 2) 1 else 0}, 1700000050000 + $i, $titleZh, $summaryZh, $zhKind, 'en')""",
            )
        }
        exec("PRAGMA user_version = 7")
    }

    private fun Connection.upgradeTo8() {
        val old = rows("PRAGMA user_version").single().getValue("user_version") as Int
        autoCommit = false
        try {
            for (sql in DatabaseSchema.upgradeStatements(old, 8)) exec(sql)
            exec("PRAGMA user_version = 8")
            commit()
        } catch (failure: Throwable) {
            rollback()
            throw failure
        } finally {
            autoCommit = true
        }
    }

    // 固定历史 9 表集合（v8 时点），不随当前 ALL_TABLES 新增 v9 表而漂移
    private val historicalTables = listOf(
        "folders", "articles", "reading_aids", "summaries", "star_graph_cache",
        "timeline_cache", "feed_sources", "recommendations", "tag_weights",
    )

    private fun Connection.snapshot() = historicalTables.associateWith { table ->
        rows("SELECT * FROM $table ORDER BY rowid")
    }

    @Test
    fun migrationV7ToV8PreservesEveryRowAndDoesNotReseedOldSources() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.buildV7Fixture()
            val before = db.snapshot()
            assertEquals(20, before.getValue("recommendations").size)
            assertEquals(12, before.getValue("articles").size)
            // v7 预置 5（arXiv/OpenAlex/Crossref/量子位/少数派），删少数派 + 2 自建 = 6 行
            assertEquals(6, before.getValue("feed_sources").size)
            db.upgradeTo8()

            assertEquals(8, (db.rows("PRAGMA user_version").single().getValue("user_version") as Int))

            // --- feed_sources 新列 ---
            val feedCols = db.rows("PRAGMA table_info(feed_sources)")
            assertEquals(
                listOf(
                    "id", "name", "type", "url", "enabled", "last_fetched_at", "created_at",
                    "last_attempt_at", "last_error",
                ),
                feedCols.map { it["name"] },
            )
            assertEquals("INTEGER", feedCols.last { it["name"] == "last_attempt_at" }["type"])
            assertEquals("TEXT", feedCols.last { it["name"] == "last_error" }["type"])
            assertEquals(0, feedCols.last { it["name"] == "last_attempt_at" }["notnull"])
            assertEquals(0, feedCols.last { it["name"] == "last_error" }["notnull"])
            assertNull(feedCols.last { it["name"] == "last_attempt_at" }["dflt_value"])
            assertNull(feedCols.last { it["name"] == "last_error" }["dflt_value"])

            // --- recommendations 25 列精确校验 ---
            val recCols = db.rows("PRAGMA table_info(recommendations)")
            assertEquals(25, recCols.size)
            val expectedNewCols = listOf(
                Triple("brief_content", "TEXT", 0),
                Triple("brief_purpose", "TEXT", 0),
                Triple("brief_kind", "TEXT", 1),
                Triple("brief_version", "INTEGER", 1),
                Triple("brief_at", "INTEGER", 0),
                Triple("brief_model", "TEXT", 0),
                Triple("brief_attempts", "INTEGER", 1),
                Triple("dedupe_key", "TEXT", 0),
            )
            assertEquals(expectedNewCols.map { it.first }, recCols.drop(17).map { it["name"] })
            for ((index, spec) in expectedNewCols.withIndex()) {
                val col = recCols[17 + index]
                assertEquals(spec.first, spec.second, col["type"])
                assertEquals(spec.first, spec.third, col["notnull"])
            }
            val defaults = recCols.drop(17).associate { it["name"] to it["dflt_value"] }
            assertEquals("'none'", defaults["brief_kind"])
            assertEquals("0", defaults["brief_version"]?.toString())
            assertEquals("0", defaults["brief_attempts"]?.toString())
            assertNull(defaults["brief_content"])
            assertNull(defaults["brief_purpose"])
            assertNull(defaults["brief_at"])
            assertNull(defaults["brief_model"])
            assertNull(defaults["dedupe_key"])

            // --- dedupe 索引（非唯一） ---
            val indexes = HashMap<String, Boolean>()
            db.createStatement().use { st ->
                st.executeQuery("PRAGMA index_list(recommendations)").use { rs ->
                    while (rs.next()) indexes[rs.getString(2)] = rs.getInt(3) == 1
                }
            }
            assertEquals(false, indexes["idx_recommendations_dedupe"])
            assertEquals(true, indexes["idx_recommendations_external"])

            val after = db.snapshot()
            val recDefaults = mapOf(
                "brief_content" to null, "brief_purpose" to null, "brief_kind" to "none",
                "brief_version" to 0, "brief_at" to null, "brief_model" to null,
                "brief_attempts" to 0, "dedupe_key" to null,
            )
            val feedDefaults = mapOf("last_attempt_at" to null, "last_error" to null)
            for ((table, rowsBefore) in before) {
                val actual = after.getValue(table)
                when (table) {
                    "recommendations" -> {
                        assertEquals(20, actual.size)
                        assertEquals(rowsBefore.map { it + recDefaults }, actual)
                        // 旧 ai_summary 原样保留
                        assertEquals("旧 AI 摘要：该研究探讨锂硫电池反应机理。", actual[0]["ai_summary"])
                    }
                    "feed_sources" -> {
                        val existing = actual.take(rowsBefore.size)
                        assertEquals(rowsBefore.map { it + feedDefaults }, existing)
                        val added = actual.drop(rowsBefore.size)
                        assertEquals(1, added.size)
                        assertEquals("arXiv 化学与材料", added[0]["name"])
                        assertEquals("atom", added[0]["type"])
                        assertEquals(
                            "https://rss.arxiv.org/atom/physics.chem-ph+cond-mat.mtrl-sci",
                            added[0]["url"],
                        )
                        assertEquals(1, added[0]["enabled"])
                        assertNull(added[0]["last_attempt_at"])
                        assertNull(added[0]["last_error"])
                        // 旧源 enabled 原样：arXiv 停用=0、Crossref 用户开启=1、已停用源=0
                        val byUrl = actual.associateBy { it["url"] as String }
                        assertEquals(0, byUrl.getValue("https://export.arxiv.org/api/query")["enabled"])
                        assertEquals(1, byUrl.getValue("https://api.crossref.org/works")["enabled"])
                        assertEquals(0, byUrl.getValue("https://example.org/disabled")["enabled"])
                        assertEquals(
                            1234L,
                            (byUrl.getValue("https://export.arxiv.org/api/query")["last_fetched_at"] as Number).toLong(),
                        )
                        assertEquals(
                            777L,
                            (byUrl.getValue("https://api.crossref.org/works")["last_fetched_at"] as Number).toLong(),
                        )
                        // v7→v8 不重插 v6/v7 预置源：已删除的少数派不会复活
                        assertFalse(byUrl.containsKey("https://sspai.com/feed"))
                        assertNotNull(byUrl["https://example.org/custom"])
                        assertNotNull(byUrl["https://www.qbitai.com/feed"])
                    }
                    else -> assertEquals(table, rowsBefore, actual)
                }
            }
            assertTrue(db.rows("PRAGMA foreign_key_check").isEmpty())

            // 重开幂等：已是 v8 不再执行任何语句，重复升级为空
            assertTrue(DatabaseSchema.upgradeStatements(8, 8).isEmpty())
            val afterSnapshot = db.snapshot()
            db.upgradeTo8()
            assertEquals(afterSnapshot, db.snapshot())
        }
    }

    @Test
    fun legacyBackfillRulesPreserveOldAiSummaryAndNeverOverwriteAi() {
        val oldAi = Recommendation(
            id = 1, sourceId = 1, externalId = "ext-1", title = "Old paper", description = "Old description",
            url = "https://example.org/rec/1", publishedAt = 1L, matchTags = emptyList(),
            aiSummary = "旧 AI 摘要：该研究探讨锂硫电池反应机理。", isRead = false, isStarred = false,
            importedToLibrary = false, createdAt = 1L, sourceName = "arXiv", sourceType = "arxiv",
            zhKind = RecommendZhKind.RULE, lang = "en",
        )
        val brief = RecommendBrief.briefForLegacy(oldAi)
        assertEquals(RecommendBriefKind.AI, brief.kind)
        assertEquals("旧 AI 摘要：该研究探讨锂硫电池反应机理。", brief.content)
        assertNull(brief.purpose)

        // 旧行无 ai_summary → 按本地规则计算
        val noAi = RecommendBrief.briefForLegacy(oldAi.copy(aiSummary = null))
        assertEquals(RecommendBriefKind.NO_ABSTRACT, noAi.kind)
        assertEquals(RecommendBrief.NO_ABSTRACT_CONTENT, noAi.content)
    }

    @Test
    fun parameterizedV1ToV7ToV8PathsCreateCompleteSchemaWithoutDuplicateAlters() {
        for (old in 1..7) {
            DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
                db.exec("PRAGMA foreign_keys = ON")
                db.createLegacySchemaTo(old)
                db.exec("PRAGMA user_version = $old")
                val hadRecommendationTable = old >= 6
                if (hadRecommendationTable) {
                    db.exec(
                        """INSERT INTO recommendations (source_id, external_id, title, description, url, published_at,
                               match_tags, ai_summary, is_read, is_starred, imported_to_library, created_at)
                           VALUES (1, 'legacy-1', 'Legacy title', 'Legacy desc', 'https://example.org/legacy',
                                   1700000000000, '[]', '旧摘要', 1, 0, 0, 1700000001000)""",
                    )
                }
                val beforeArticle = db.rows("SELECT * FROM articles ORDER BY id")
                val beforeFeed = if (hadRecommendationTable) db.rows("SELECT * FROM feed_sources ORDER BY id") else emptyList()
                val beforeRec = if (hadRecommendationTable) db.rows("SELECT * FROM recommendations ORDER BY id") else emptyList()
                val statements = DatabaseSchema.upgradeStatements(old, 8)
                assertTrue("old=$old should have statements", statements.isNotEmpty())
                for (sql in statements) {
                    val low = sql.lowercase()
                    for (bad in listOf("drop ", "delete ", "update ", "truncate ", "rename ", "replace into")) {
                        assertFalse("old=$old destructive SQL: $sql", low.contains(bad))
                    }
                    db.exec(sql)
                }
                db.exec("PRAGMA user_version = 8")

                // 列数：feed_sources 9、recommendations 25（无重复列）
                val feedCols = db.rows("PRAGMA table_info(feed_sources)").map { it["name"] }
                assertEquals("old=$old feed columns", 9, feedCols.size)
                assertEquals(feedCols.size, feedCols.distinct().size)
                assertEquals(
                    listOf("last_attempt_at", "last_error"),
                    feedCols.drop(7),
                )
                val recCols = db.rows("PRAGMA table_info(recommendations)").map { it["name"] }
                assertEquals("old=$old rec columns", 25, recCols.size)
                assertEquals(recCols.size, recCols.distinct().size)
                assertEquals(
                    listOf(
                        "title_zh", "summary_zh", "zh_kind", "lang",
                        "brief_content", "brief_purpose", "brief_kind", "brief_version",
                        "brief_at", "brief_model", "brief_attempts", "dedupe_key",
                    ),
                    recCols.drop(13),
                )
                // 索引
                val indexNames = db.rows("PRAGMA index_list(recommendations)").map { it["name"] }
                assertTrue("old=$old dedupe index", indexNames.contains("idx_recommendations_dedupe"))
                assertTrue("old=$old external index", indexNames.contains("idx_recommendations_external"))
                // 种子源数量：内置 3 + 中文 2 + arXiv 化学与材料 1 = 6
                val sources = db.rows("SELECT name, type, url, enabled FROM feed_sources ORDER BY id")
                assertEquals("old=$old source count", 6, sources.size)
                assertEquals(6, sources.map { it["url"] }.distinct().size)
                val byUrl = sources.associateBy { it["url"] as String }
                assertEquals(0, byUrl.getValue("https://api.crossref.org/works")["enabled"])
                assertEquals(1, byUrl.getValue("https://export.arxiv.org/api/query")["enabled"])
                assertEquals(1, byUrl.getValue("https://www.qbitai.com/feed")["enabled"])
                assertEquals(1, byUrl.getValue("https://rss.arxiv.org/atom/physics.chem-ph+cond-mat.mtrl-sci")["enabled"])
                // 旧数据保留
                val afterArticles = db.rows("SELECT * FROM articles ORDER BY id")
                assertEquals(beforeArticle.size, afterArticles.size)
                for (i in beforeArticle.indices) {
                    val beforeRow = beforeArticle[i]
                    val afterRow = afterArticles[i]
                    for ((key, value) in beforeRow) {
                        assertEquals("old=$old article column $key", value, afterRow[key])
                    }
                }
                if (hadRecommendationTable) {
                    val recDefaults = mapOf(
                        "brief_content" to null, "brief_purpose" to null, "brief_kind" to "none",
                        "brief_version" to 0, "brief_at" to null, "brief_model" to null,
                        "brief_attempts" to 0, "dedupe_key" to null,
                    )
                    val defaultsByOld = when (old) {
                        6 -> recDefaults + mapOf(
                            "title_zh" to null, "summary_zh" to null, "zh_kind" to "none", "lang" to null,
                        )
                        else -> recDefaults
                    }
                    val feedDefaults = mapOf("last_attempt_at" to null, "last_error" to null)
                    assertEquals(
                        beforeRec.map { it + defaultsByOld },
                        db.rows("SELECT * FROM recommendations ORDER BY id"),
                    )
                    val feedRows = db.rows("SELECT * FROM feed_sources ORDER BY id")
                    // 旧源（前 beforeFeed.size 行）保持不变 + 新列 null
                    assertEquals(
                        beforeFeed.map { it + feedDefaults },
                        feedRows.take(beforeFeed.size),
                    )
                }
                assertTrue("old=$old fk check", db.rows("PRAGMA foreign_key_check").isEmpty())
                assertTrue(DatabaseSchema.upgradeStatements(8, 8).isEmpty())
            }
        }
    }
}
