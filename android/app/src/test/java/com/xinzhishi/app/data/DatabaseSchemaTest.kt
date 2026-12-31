package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DatabaseSchemaTest {
    private val v5Columns = listOf(
        "item_type text not null default 'article'",
        "local_file_path text",
        "progress_percent integer not null default 0",
        "progress_page integer not null default 0",
        "progress_seconds integer not null default 0",
        "last_read_at integer not null default 0",
    )

    private val v7Columns = listOf(
        "title_zh text",
        "summary_zh text",
        "zh_kind text not null default 'none'",
        "lang text",
    )

    private val v8RecColumns = listOf(
        "brief_content text",
        "brief_purpose text",
        "brief_kind text not null default 'none'",
        "brief_version integer not null default 0",
        "brief_at integer",
        "brief_model text",
        "brief_attempts integer not null default 0",
        "dedupe_key text",
    )

    @Test
    fun freshSchemaCreatesAllV7TablesColumnsAndIndexes() {
        val sql = DatabaseSchema.createStatements().joinToString("\n").lowercase()
        for (table in DatabaseSchema.ALL_TABLES) {
            assertTrue("missing table $table", sql.contains("create table if not exists $table"))
        }
        // articles 必须包含 v2 已读/星标/阅读时间列（新装与升级都需要）
        assertTrue(sql.contains("is_read integer not null default 0"))
        assertTrue(sql.contains("is_starred integer not null default 0"))
        assertTrue(sql.contains("read_at integer"))
        // v3 索引
        assertTrue(sql.contains("idx_reading_aids_expires"))
        assertTrue(sql.contains("idx_timeline_cache_date"))
        // 配置/唯一约束
        assertTrue(sql.contains("article_id integer not null unique"))
        assertTrue(sql.contains("unique(summary_type, year, week_of_year, month)"))
        assertTrue(sql.contains("unique(year, month, day)"))
        // v4：summaries 内容指纹列
        assertTrue(sql.contains("content_fingerprint text not null default ''"))
        // v5：articles 统一资料类型与阅读进度字段（全部带安全默认值）
        for (col in v5Columns) {
            assertTrue("fresh v5 schema missing column: $col", sql.contains(col))
        }
        assertEquals(9, DatabaseSchema.VERSION)
        assertEquals(9, AppDatabase.DB_VERSION)
        assertV7Create(DatabaseSchema.createStatements(), expectV8 = true)
        // v8：recommendations 8 列 + dedupe 索引 + feed_sources 2 列
        for (col in v8RecColumns) {
            assertTrue("fresh v8 schema missing column: $col", sql.contains(col))
        }
        assertTrue(sql.contains("last_attempt_at integer"))
        assertTrue(sql.contains("last_error text"))
        assertTrue(sql.contains("idx_recommendations_dedupe on recommendations(dedupe_key)"))
        assertTrue(sql.contains("rss.arxiv.org/atom/physics.chem-ph+cond-mat.mtrl-sci"))
        // 全新安装 Crossref 默认关闭（实验性）；arXiv/OpenAlex/中文源默认开启
        val crossrefSeed = DatabaseSchema.createStatements().single { it.contains("api.crossref.org/works") && it.startsWith("INSERT") }
        assertTrue(crossrefSeed.contains(", 0, CAST("))
        // v6：每日推荐三张表、唯一去重索引与预置科研源
        for (table in listOf("feed_sources", "recommendations", "tag_weights")) {
            assertTrue("missing v6 table $table", sql.contains("create table if not exists $table"))
        }
        assertTrue(sql.contains("create unique index if not exists idx_recommendations_external on recommendations(external_id)"))
        assertTrue(sql.contains("https://export.arxiv.org/api/query"))
        assertTrue(sql.contains("https://api.openalex.org/works"))
        assertTrue(sql.contains("https://api.crossref.org/works"))
        // v9：划线批注与离线正文快照表、索引、外键（不加冗余 uuid 索引）
        assertTrue(sql.contains("create table if not exists annotations"))
        assertTrue(sql.contains("create table if not exists article_snapshots"))
        assertTrue(sql.contains("uuid text not null unique"))
        assertTrue(sql.contains("foreign key(article_id) references articles(id) on delete cascade"))
        assertTrue(sql.contains("idx_annotations_article_pos on annotations(article_id, start_offset, created_at)"))
        assertTrue(sql.contains("idx_annotations_article_created on annotations(article_id, created_at, id)"))
        assertFalse(sql.contains("idx_annotations_uuid"))
        assertTrue(sql.contains("start_offset integer not null default -1"))
        assertTrue(sql.contains("end_offset integer not null default -1"))
        assertTrue(sql.contains("content_hash text not null default ''"))
        assertTrue(sql.contains("text_rule_version integer not null default 1"))
        assertTrue(sql.contains("revision integer not null default 1"))
        assertTrue(sql.contains("article_id integer primary key"))
        assertTrue(sql.contains("byte_size integer not null default 0"))
    }

    @Test
    fun upgradeFromV6ToV7OnlyAddsFourColumnsAndSeeds() {
        val sql = DatabaseSchema.upgradeStatements(6, 7).map { it.lowercase() }
        assertEquals(v7Columns.map { "alter table recommendations add column $it" }, sql.take(4))
        assertEquals(DatabaseSchema.DEFAULT_ZH_FEED_SOURCES.size, sql.size - 4)
        assertTrue(sql.drop(4).all { it.startsWith("insert or ignore into feed_sources ") })
        assertTrue(DatabaseSchema.upgradeStatements(7, 7).isEmpty())
    }

    @Test
    fun upgradeFromV5OrV2ToV7CreatesCompleteRecommendationsOnce() {
        for (old in listOf(5, 2)) {
            val statements = DatabaseSchema.upgradeStatements(old, 7)
        assertV7Create(statements)
            val alters = statements.map { it.lowercase() }.filter { it.startsWith("alter table ") }
            val expected = if (old == 2) v5Columns.map { "alter table articles add column $it" } else emptyList()
            assertEquals(expected, alters)
            for (statement in statements) {
                val sql = statement.lowercase()
                assertTrue(
                    "unexpected SQL for v$old → v7: $sql",
                    sql.startsWith("create table if not exists ") || sql.startsWith("create index if not exists ") ||
                        sql.startsWith("create unique index if not exists ") || sql in expected ||
                        sql.startsWith("insert or ignore into feed_sources "),
                )
                for (bad in listOf("drop ", "delete ", "update ", "truncate ", "rename ", "replace into")) {
                    assertFalse(sql.contains(bad))
                }
            }
        }
    }

    private fun assertV7Create(statements: List<String>, expectV8: Boolean = false) {
        val sql = statements.map { it.lowercase() }
        val create = sql.single { it.startsWith("create table if not exists recommendations ") }
        val columns = create.substringAfter('(').split(',').map { it.trim() }
        for (column in v7Columns) {
            val name = column.substringBefore(' ')
            assertEquals(column, columns.single { it.startsWith("$name ") })
        }
        if (expectV8) {
            for (column in v8RecColumns) {
                val name = column.substringBefore(' ')
                assertEquals(column, columns.single { it.startsWith("$name ") })
            }
            val feedCreate = sql.single { it.startsWith("create table if not exists feed_sources ") }
            assertTrue(feedCreate.contains("last_attempt_at integer"))
            assertTrue(feedCreate.contains("last_error text"))
        } else {
            assertFalse(columns.any { it.startsWith("brief_content ") })
        }
        assertFalse(sql.any { it.startsWith("alter table recommendations ") })
        val zh = DatabaseSchema.DEFAULT_ZH_FEED_SOURCES
        val allZh = zh + DatabaseSchema.V8_SEED_FEED_SOURCES +
            DatabaseSchema.ZH_CATALOG_FEED_SOURCES + DatabaseSchema.EN_CATALOG_FEED_SOURCES
        assertTrue(zh.size >= 2)
        assertEquals(allZh.size, allZh.distinctBy { it.url }.size)
        assertTrue(allZh.all { it.url.startsWith("https://") && SafeNetworkPolicy.isAllowedUrl(it.url) })
        val expectedSeeds = DatabaseSchema.DEFAULT_FEED_SOURCES.size + DatabaseSchema.DEFAULT_ZH_FEED_SOURCES.size +
            if (expectV8) DatabaseSchema.V8_SEED_FEED_SOURCES.size else 0
        assertEquals(expectedSeeds, sql.count { it.startsWith("insert or ignore into feed_sources ") })
    }

    @Test
    fun upgradeFromV7ToV8IsPureIncrementalAndOnlySeedsOneNewSource() {
        val stmts = DatabaseSchema.upgradeStatements(7, 8)
        val lower = stmts.map { it.lowercase() }
        val expectedAlters = listOf(
            "alter table feed_sources add column last_attempt_at integer",
            "alter table feed_sources add column last_error text",
        ) + v8RecColumns.map { "alter table recommendations add column $it" }
        assertEquals(expectedAlters, lower.filter { it.startsWith("alter table ") })
        assertEquals(1, lower.count { it.startsWith("create index if not exists idx_recommendations_dedupe") })
        val seeds = lower.filter { it.startsWith("insert or ignore into feed_sources ") }
        assertEquals(1, seeds.size)
        assertTrue(seeds.single().contains("rss.arxiv.org/atom/physics.chem-ph+cond-mat.mtrl-sci"))
        // v7→v8 绝不重插 v6/v7 预置源，尊重用户已删除/停用的旧源
        assertFalse(seeds.any { it.contains("api.crossref.org") || it.contains("qbitai.com") || it.contains("sspai.com") })
        for (s in lower) {
            for (bad in listOf("drop ", "delete ", "update ", "truncate ", "rename ", "replace into")) {
                assertFalse("v7→v8 destructive statement: $s", s.contains(bad))
            }
        }
    }

    @Test
    fun upgradeFromV6ToV8AddsV7ThenV8WithoutDuplicateColumns() {
        val stmts = DatabaseSchema.upgradeStatements(6, 8).map { it.lowercase() }
        val alters = stmts.filter { it.startsWith("alter table ") }
        assertEquals(
            v7Columns.map { "alter table recommendations add column $it" } +
                listOf(
                    "alter table feed_sources add column last_attempt_at integer",
                    "alter table feed_sources add column last_error text",
                ) +
                v8RecColumns.map { "alter table recommendations add column $it" },
            alters,
        )
        // 只出现一次 recommend 列的 ALTER，无重复列
        assertEquals(alters.size, alters.distinct().size)
        assertEquals(3, stmts.count { it.startsWith("insert or ignore into feed_sources ") })
        assertTrue(stmts.any { it.contains("idx_recommendations_dedupe") })
    }

    @Test
    fun upgradeFromV1ToV8BuildsFullV8SchemaDirectlyWithoutAltersForNewTables() {
        val stmts = DatabaseSchema.upgradeStatements(1, 8)
        val lower = stmts.map { it.lowercase() }
        // 新建 feed_sources/recommendations 直接为 v8 完整列，不再对它们 ALTER
        assertFalse(lower.any { it.startsWith("alter table recommendations") })
        assertFalse(lower.any { it.startsWith("alter table feed_sources") })
        val recCreate = lower.single { it.startsWith("create table if not exists recommendations") }
        for (col in v7Columns + v8RecColumns) {
            assertTrue(recCreate.contains(col.substringBefore(" text").substringBefore(" integer")))
        }
        val feedCreate = lower.single { it.startsWith("create table if not exists feed_sources") }
        assertTrue(feedCreate.contains("last_attempt_at integer"))
        assertTrue(feedCreate.contains("last_error text"))
        assertTrue(lower.any { it.contains("idx_recommendations_dedupe") })
        // 播种 3 内置 + 2 中文 + 1 arXiv 化学与材料 = 6
        val seeds = lower.filter { it.startsWith("insert or ignore into feed_sources ") }
        assertEquals(6, seeds.size)
        for (s in lower) {
            for (bad in listOf("drop ", "delete ", "update ", "truncate ", "rename ", "replace into")) {
                assertFalse("v1→v8 destructive statement: $s", s.contains(bad))
            }
        }
    }

    @Test
    fun allUpgradePathsToV8AreAdditiveAndIdempotentAtV8() {
        for (old in 1..7) {
            val stmts = DatabaseSchema.upgradeStatements(old, 8)
            assertTrue("old=$old should not be empty", stmts.isNotEmpty())
            for (s in stmts.map { it.lowercase() }) {
                for (bad in listOf("drop ", "delete ", "update ", "truncate ", "rename ", "replace into")) {
                    assertFalse("old=$old destructive statement: $s", s.contains(bad))
                }
            }
            // 同一路径中同一 ALTER 不重复
            val alters = stmts.map { it.lowercase() }.filter { it.startsWith("alter table ") }
            assertEquals("old=$old duplicate alter", alters.size, alters.distinct().size)
        }
        assertTrue(DatabaseSchema.upgradeStatements(8, 8).isEmpty())
    }

    @Test
    fun freshSchemaHasNoDestructiveStatements() {
        for (stmt in DatabaseSchema.createStatements()) {
            val s = stmt.lowercase()
            for (bad in listOf("drop table", "drop index", "delete from", "update ", "alter table")) {
                assertFalse("fresh schema must not contain '$bad': $stmt", s.contains(bad))
            }
        }
    }

    @Test
    fun upgradeFromV2ToV3OnlyAddsNewTablesAndIndexes() {
        val stmts = DatabaseSchema.upgradeStatements(2, 3)
        val joined = stmts.joinToString("\n").lowercase()
        assertTrue(stmts.isNotEmpty())
        // 不重建/删除 v2 的 folders/articles 数据
        assertFalse(joined.contains("alter table articles"))
        assertFalse(joined.contains("create table if not exists articles"))
        assertFalse(joined.contains("create table if not exists folders"))
        for (table in listOf("reading_aids", "summaries", "star_graph_cache", "timeline_cache")) {
            assertTrue("missing v3 table $table", joined.contains("create table if not exists $table"))
        }
        assertTrue(joined.contains("idx_reading_aids_expires"))
        assertTrue(joined.contains("idx_timeline_cache_date"))
        for (s in stmts) {
            val low = s.lowercase()
            assertTrue("only additive statements expected: $s", low.startsWith("create "))
            for (bad in listOf("drop ", "delete ", "update ", "truncate ")) {
                assertFalse("destructive statement: $s", low.contains(bad))
            }
        }
    }

    @Test
    fun upgradeFromV1ToV3IncludesV2AlterAndV3Tables() {
        val joined = DatabaseSchema.upgradeStatements(1, 3).joinToString("\n").lowercase()
        assertTrue(joined.contains("alter table articles add column is_read"))
        assertTrue(joined.contains("alter table articles add column is_starred"))
        assertTrue(joined.contains("alter table articles add column read_at"))
        assertTrue(joined.contains("create table if not exists reading_aids"))
        assertTrue(joined.contains("create table if not exists summaries"))
        assertTrue(joined.contains("create table if not exists star_graph_cache"))
        assertTrue(joined.contains("create table if not exists timeline_cache"))
    }

    @Test
    fun upgradeSameOrOlderVersionIsNoop() {
        assertTrue(DatabaseSchema.upgradeStatements(3, 3).isEmpty())
        assertTrue(DatabaseSchema.upgradeStatements(4, 4).isEmpty())
        assertTrue(DatabaseSchema.upgradeStatements(5, 5).isEmpty())
        assertTrue(DatabaseSchema.upgradeStatements(6, 6).isEmpty())
        assertTrue(DatabaseSchema.upgradeStatements(5, 4).isEmpty())
        assertTrue(DatabaseSchema.upgradeStatements(6, 5).isEmpty())
        assertTrue(DatabaseSchema.upgradeStatements(8, 8).isEmpty())
        assertTrue(DatabaseSchema.upgradeStatements(9, 9).isEmpty())
        assertTrue(DatabaseSchema.upgradeStatements(9, 8).isEmpty())
    }

    @Test
    fun upgradeFromV8ToV9OnlyAddsTwoTablesAndTwoIndexes() {
        val stmts = DatabaseSchema.upgradeStatements(8, 9)
        assertEquals(4, stmts.size)
        val lower = stmts.map { it.lowercase() }
        assertTrue(lower[0].startsWith("create table if not exists annotations"))
        assertTrue(lower[1].startsWith("create table if not exists article_snapshots"))
        assertTrue(lower[2].startsWith("create index if not exists idx_annotations_article_pos"))
        assertTrue(lower[3].startsWith("create index if not exists idx_annotations_article_created"))
        for (s in lower) {
            for (bad in listOf("drop ", "delete from", "update ", "alter ", "truncate ", "replace into", "insert ")) {
                assertFalse("v8→v9 must be pure additive: $s", s.contains(bad))
            }
        }
    }

    @Test
    fun upgradeFromV5ToV6OnlyAddsRecommendationTablesIndexesAndPresetSources() {
        val stmts = DatabaseSchema.upgradeStatements(5, 6)
        val texts = stmts.map { it.lowercase() }
        val joined = texts.joinToString("\n")
        for (table in listOf("feed_sources", "recommendations", "tag_weights")) {
            assertTrue("missing v6 table $table", joined.contains("create table if not exists $table"))
        }
        assertTrue(joined.contains("idx_recommendations_external"))
        assertTrue(joined.contains("idx_recommendations_source"))
        assertTrue(joined.contains("idx_recommendations_is_read"))
        for (seed in listOf("arxiv", "openalex", "crossref")) {
            assertTrue("missing preset source $seed", joined.contains("'$seed'"))
        }
        assertTrue(joined.contains("https://export.arxiv.org/api/query"))
        assertTrue(joined.contains("https://api.openalex.org/works"))
        assertTrue(joined.contains("https://api.crossref.org/works"))
        // 不触碰任何 v5 旧表，不新增/修改旧表数据
        for (legacy in listOf("articles", "folders", "reading_aids", "summaries", "star_graph_cache", "timeline_cache")) {
            assertFalse("v5→v6 must not alter $legacy", joined.contains("alter table $legacy"))
            assertFalse("v5→v6 must not drop $legacy", joined.contains("drop table $legacy"))
            assertFalse("v5→v6 must not delete $legacy", joined.contains("delete from $legacy"))
            assertFalse("v5→v6 must not update $legacy", joined.contains("update $legacy"))
        }
        for (s in texts) {
            assertTrue(
                "unexpected v5→v6 statement: $s",
                s.startsWith("create table if not exists") ||
                    s.startsWith("create unique index if not exists") ||
                    s.startsWith("create index if not exists") ||
                    s.startsWith("insert or ignore into feed_sources"),
            )
            for (bad in listOf("drop ", "delete ", "update ", "truncate ", "alter table ")) {
                assertFalse("destructive statement: $s", s.contains(bad))
            }
        }
    }

    @Test
    fun upgradeFromV3ToV4OnlyAddsSummariesFingerprintColumn() {
        val stmts = DatabaseSchema.upgradeStatements(3, 4)
        assertEquals(1, stmts.size)
        val s = stmts[0].lowercase()
        assertEquals("alter table summaries add column content_fingerprint text not null default ''", s)
        for (bad in listOf("drop ", "delete ", "update ", "truncate ")) {
            assertFalse(s.contains(bad))
        }
    }

    @Test
    fun upgradeFromV2ToV4CreatesV3TablesWithFingerprintWithoutDuplicateAlter() {
        val joined = DatabaseSchema.upgradeStatements(2, 4).joinToString("\n").lowercase()
        assertTrue(joined.contains("create table if not exists summaries"))
        assertTrue(joined.contains("content_fingerprint text not null default ''"))
        // v2→v4 直接按新表结构创建 summaries，不能再执行 ALTER（避免重复列）
        assertFalse(joined.contains("alter table summaries"))
        assertFalse(joined.contains("alter table articles"))
    }

    @Test
    fun upgradeFromV4ToV5OnlyAddsArticlesColumnsWithSafeDefaults() {
        val stmts = DatabaseSchema.upgradeStatements(4, 5)
        // 仅 6 条纯增量 ALTER TABLE articles ADD COLUMN，绝不 DROP/DELETE/UPDATE
        assertEquals(6, stmts.size)
        val expected = listOf(
            "alter table articles add column item_type text not null default 'article'",
            "alter table articles add column local_file_path text",
            "alter table articles add column progress_percent integer not null default 0",
            "alter table articles add column progress_page integer not null default 0",
            "alter table articles add column progress_seconds integer not null default 0",
            "alter table articles add column last_read_at integer not null default 0",
        )
        assertEquals(expected, stmts.map { it.lowercase() })
        for (s in stmts) {
            val low = s.lowercase()
            assertTrue("v4→v5 must only ADD COLUMN: $s", low.startsWith("alter table articles add column"))
            for (bad in listOf("drop ", "delete ", "update ", "truncate ", "rename ", "create table")) {
                assertFalse("destructive/non-additive statement: $s", low.contains(bad))
            }
        }
        // 不得触碰 v2 旧列、summaries、reading_aids 等旧表
        val joined = stmts.joinToString("\n").lowercase()
        for (legacy in listOf("add column is_read", "add column is_starred", "add column read_at", "summaries", "reading_aids", "folders", "cover_path")) {
            assertFalse("v4→v5 must not touch legacy column/table $legacy", joined.contains(legacy))
        }
        // 每个新增列都安全兼容旧数据（NOT NULL 列必须带 DEFAULT）
        assertTrue(joined.contains("item_type text not null default 'article'"))
        assertTrue(joined.contains("progress_percent integer not null default 0"))
        assertTrue(joined.contains("progress_page integer not null default 0"))
        assertTrue(joined.contains("progress_seconds integer not null default 0"))
        assertTrue(joined.contains("last_read_at integer not null default 0"))
        assertTrue(joined.contains("local_file_path text") && !joined.contains("local_file_path text not null"))
    }

    @Test
    fun upgradeFromV2ToV5CreatesV3TablesAndAddsV5ArticleColumnsWithoutAlterDuplicates() {
        val stmts = DatabaseSchema.upgradeStatements(2, 5)
        val texts = stmts.map { it.lowercase() }
        val joined = texts.joinToString("\n")
        // v3 四张表按最新结构创建（summaries 自带 content_fingerprint）
        for (table in listOf("reading_aids", "summaries", "star_graph_cache", "timeline_cache")) {
            assertTrue("missing v3 table $table", joined.contains("create table if not exists $table"))
        }
        assertTrue(joined.contains("content_fingerprint text not null default ''"))
        // 不得 ALTER summaries / 不得重复 ALTER v2 旧列（v2 已有 is_read/is_starred/read_at，v3 建表已含指纹列）
        assertFalse(joined.contains("alter table summaries"))
        assertFalse(joined.contains("add column is_read"))
        assertFalse(joined.contains("add column is_starred"))
        assertFalse(joined.contains("add column read_at"))
        // v5 articles 的 6 条增量列完整存在
        val v5Stmts = texts.filter { it.startsWith("alter table articles add column") }
        assertEquals(6, v5Stmts.size)
        for (col in v5Columns) {
            assertTrue("v2→v5 missing column $col", joined.contains("articles add column $col"))
        }
        // 所有语句纯增量：CREATE IF NOT EXISTS 或 ALTER ADD COLUMN，无 DROP/DELETE/UPDATE
        for (s in texts) {
            assertTrue("unexpected statement: $s", s.startsWith("create table if not exists") ||
                s.startsWith("create index if not exists") || s.startsWith("alter table articles add column"))
            for (bad in listOf("drop ", "delete ", "update ", "truncate ", "rename ")) {
                assertFalse("destructive statement: $s", s.contains(bad))
            }
        }
    }

    @Test
    fun upgradeFromV3ToV5IncludesSummariesFingerprintAndV5ArticlesColumns() {
        val joined = DatabaseSchema.upgradeStatements(3, 5).joinToString("\n").lowercase()
        assertTrue(joined.contains("alter table summaries add column content_fingerprint"))
        val v5Count = joined.lines().count { it.startsWith("alter table articles add column") }
        assertEquals(6, v5Count)
        // v3 已存在 v3 表，不重复创建
        assertFalse(joined.contains("create table if not exists reading_aids"))
        assertFalse(joined.contains("create table if not exists summaries"))
    }

    @Test
    fun upgradeFromV1ToV5IncludesV2AltersV3TablesAndV5ColumnsWithoutDuplicateSummariesAlter() {
        val joined = DatabaseSchema.upgradeStatements(1, 5).joinToString("\n").lowercase()
        assertTrue(joined.contains("alter table articles add column is_read"))
        assertTrue(joined.contains("alter table articles add column is_starred"))
        assertTrue(joined.contains("alter table articles add column read_at"))
        assertTrue(joined.contains("create table if not exists summaries"))
        // summaries 由 v3 建表直接带 content_fingerprint，不能再 ALTER
        assertFalse(joined.contains("alter table summaries"))
        // v5 新增 6 列
        val v5Count = joined.lines().count { it.startsWith("alter table articles add column") }
        assertEquals(3 + 6, v5Count)
        for (col in v5Columns) {
            assertTrue("v1→v5 missing column $col", joined.contains("articles add column $col"))
        }
    }

    @Test
    fun allUpgradePathsFromV1ToV5ContainNoDropOrDeleteOrUpdate() {
        for (old in 1..4) {
            for (stmt in DatabaseSchema.upgradeStatements(old, 5)) {
                val low = stmt.lowercase()
                for (bad in listOf("drop ", "delete ", "update ", "truncate ", "insert into", "replace into")) {
                    assertFalse("destructive/unexpected statement in $old→5: $stmt", low.contains(bad))
                }
            }
        }
    }
}
