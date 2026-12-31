package com.xinzhishi.app.data

/**
 * SQLite Schema v7 定义（纯 Kotlin，便于 JVM 单元测试验证迁移 SQL）。
 *
 * v1: folders + articles（基础字段）
 * v2: articles 增加 is_read / is_starred / read_at 与索引
 * v3: 新增 AI 帮读缓存 reading_aids、定期汇总 summaries、知识星图缓存 star_graph_cache、
 *     时间线统计缓存 timeline_cache；只新增表/索引，不修改或删除 v2 已有数据。
 * v4: summaries 增加 content_fingerprint（文章集合指纹，用于数据变动后自动失效重建 AI 总结）；
 *     仅 ALTER TABLE ADD COLUMN，不修改/删除任何旧数据。
 * v5: articles 增加 item_type / local_file_path / progress_percent / progress_page /
 *     progress_seconds / last_read_at（统一资料类型与阅读进度记忆）；纯增量 ALTER ADD COLUMN，
 *     全部带安全默认值，旧数据 100% 保留，绝不含 DROP/DELETE。
 * v6: 每日推荐新增 feed_sources / recommendations / tag_weights 三张表与索引，
 *     并预置 arXiv / OpenAlex / Crossref 三个公开合法科研源；纯增量 CREATE IF NOT EXISTS，
 *     旧表与旧数据 100% 保留，绝不含 DROP/DELETE/UPDATE。
 * v7: recommendations 新增中文标题、摘要、来源类型和语言，按 URL 去重添加中文源。
 * v8: recommendations 新增 brief 8 列与 dedupe 索引；feed_sources 新增 last_attempt_at/last_error；
 *     新增内置 arXiv 化学与材料 Atom 源；全新安装 Crossref 默认关闭（实验性）；
 *     目录新增科学网新闻与 Phys.org 化学/纳米。纯增量 ALTER/CREATE/INSERT OR IGNORE。
 * v9: 新增 annotations（划线高亮与批注）与 article_snapshots（离线正文快照元数据）两张表
 *     及 2 个位置/创建顺序索引；纯增量 CREATE TABLE/INDEX IF NOT EXISTS，不触碰旧 9 表，
 *     不重播推荐源，绝不包含 DROP/DELETE/UPDATE/ALTER。
 */
object DatabaseSchema {
    const val VERSION = 9
    const val DEFAULT_FOLDER_NAME = "未分类"

    const val TABLE_FOLDERS = "folders"
    const val TABLE_ARTICLES = "articles"
    const val TABLE_READING_AIDS = "reading_aids"
    const val TABLE_SUMMARIES = "summaries"
    const val TABLE_STAR_GRAPH_CACHE = "star_graph_cache"
    const val TABLE_TIMELINE_CACHE = "timeline_cache"
    const val TABLE_FEED_SOURCES = "feed_sources"
    const val TABLE_RECOMMENDATIONS = "recommendations"
    const val TABLE_TAG_WEIGHTS = "tag_weights"
    const val TABLE_ANNOTATIONS = "annotations"
    const val TABLE_ARTICLE_SNAPSHOTS = "article_snapshots"

    val ALL_TABLES = listOf(
        TABLE_FOLDERS,
        TABLE_ARTICLES,
        TABLE_READING_AIDS,
        TABLE_SUMMARIES,
        TABLE_STAR_GRAPH_CACHE,
        TABLE_TIMELINE_CACHE,
        TABLE_FEED_SOURCES,
        TABLE_RECOMMENDATIONS,
        TABLE_TAG_WEIGHTS,
        TABLE_ANNOTATIONS,
        TABLE_ARTICLE_SNAPSHOTS,
    )

    private val CREATE_FOLDERS = """
        CREATE TABLE IF NOT EXISTS folders (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name TEXT NOT NULL UNIQUE,
            created_at INTEGER NOT NULL,
            sort_order INTEGER NOT NULL DEFAULT 0
        )
    """.trimIndent()

    private val CREATE_ARTICLES = """
        CREATE TABLE IF NOT EXISTS articles (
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
    """.trimIndent()

    private val ARTICLE_INDEXES = listOf(
        "CREATE INDEX IF NOT EXISTS idx_articles_folder ON articles(folder_id)",
        "CREATE INDEX IF NOT EXISTS idx_articles_created ON articles(created_at)",
        "CREATE INDEX IF NOT EXISTS idx_articles_read ON articles(is_read)",
        "CREATE INDEX IF NOT EXISTS idx_articles_starred ON articles(is_starred)",
    )

    // ----- DB v3 新表 -----
    private val CREATE_READING_AIDS = """
        CREATE TABLE IF NOT EXISTS reading_aids (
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
    """.trimIndent()

    /** 真实历史 v3 结构（尚无 v4 content_fingerprint 列，供逐级 3→4 升级使用）。 */
    private val CREATE_SUMMARIES_LEGACY = """
        CREATE TABLE IF NOT EXISTS summaries (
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
    """.trimIndent()

    private val CREATE_SUMMARIES = """
        CREATE TABLE IF NOT EXISTS summaries (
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
    """.trimIndent()

    private val CREATE_STAR_GRAPH_CACHE = """
        CREATE TABLE IF NOT EXISTS star_graph_cache (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            generated_at INTEGER NOT NULL UNIQUE,
            nodes_json TEXT NOT NULL,
            edges_json TEXT NOT NULL
        )
    """.trimIndent()

    private val CREATE_TIMELINE_CACHE = """
        CREATE TABLE IF NOT EXISTS timeline_cache (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            year INTEGER NOT NULL,
            month INTEGER NOT NULL,
            day INTEGER NOT NULL,
            article_count INTEGER NOT NULL,
            cached_at INTEGER NOT NULL,
            UNIQUE(year, month, day)
        )
    """.trimIndent()

    private val V3_INDEXES = listOf(
        "CREATE INDEX IF NOT EXISTS idx_reading_aids_expires ON reading_aids(expires_at)",
        "CREATE INDEX IF NOT EXISTS idx_summaries_lookup ON summaries(summary_type, year, week_of_year, month)",
        "CREATE INDEX IF NOT EXISTS idx_timeline_cache_date ON timeline_cache(year, month, day DESC)",
    )

    private fun v3Statements(includeFingerprint: Boolean) = listOf(
        CREATE_READING_AIDS,
        if (includeFingerprint) CREATE_SUMMARIES else CREATE_SUMMARIES_LEGACY,
        CREATE_STAR_GRAPH_CACHE,
        CREATE_TIMELINE_CACHE,
    ) + V3_INDEXES

    private val V3_STATEMENTS = v3Statements(includeFingerprint = true)

    // ----- DB v6 每日推荐新表 -----
    data class DefaultFeedSource(
        val name: String,
        val type: String,
        val url: String,
        /** 仅影响全新安装与 oldVersion < 6 首次播种；升级用户已有行绝不被改写 */
        val defaultEnabled: Boolean = true,
        /** 设置页展示的源更新节奏文案（不驱动统一 6h 自动刷新调度） */
        val rhythm: String = "",
        /** 设置页副标提示（如 HTTP 原文、实验性、摘要极短） */
        val note: String = "",
    )

    val DEFAULT_FEED_SOURCES = listOf(
        DefaultFeedSource(
            "arXiv", "arxiv", "https://export.arxiv.org/api/query",
            rhythm = "约每 6 小时 / 工作日日更",
        ),
        DefaultFeedSource(
            "OpenAlex", "openalex", "https://api.openalex.org/works",
            rhythm = "约每 12 小时 / 每日索引",
        ),
        DefaultFeedSource(
            "Crossref", "crossref", "https://api.crossref.org/works",
            defaultEnabled = false,
            rhythm = "约每 6 小时 / 每日登记",
            note = "实验性：近 30 天登记且带摘要，但相关度噪声约 20–30%",
        ),
    )

    private val CREATE_FEED_SOURCES = """
        CREATE TABLE IF NOT EXISTS feed_sources (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name TEXT NOT NULL,
            type TEXT NOT NULL,
            url TEXT NOT NULL UNIQUE,
            enabled INTEGER NOT NULL DEFAULT 1,
            last_fetched_at INTEGER,
            created_at INTEGER NOT NULL
        )
    """.trimIndent()

    private val V8_FEED_SOURCE_COLUMNS = listOf(
        "last_attempt_at INTEGER",
        "last_error TEXT",
    )
    private val V8_FEED_SOURCE_ALTER_STATEMENTS =
        V8_FEED_SOURCE_COLUMNS.map { "ALTER TABLE feed_sources ADD COLUMN $it" }

    private fun createFeedSources(extraColumns: List<String>): String {
        val extra = if (extraColumns.isEmpty()) {
            ""
        } else {
            ",\n            " + extraColumns.joinToString(",\n            ")
        }
        return """
            CREATE TABLE IF NOT EXISTS feed_sources (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                type TEXT NOT NULL,
                url TEXT NOT NULL UNIQUE,
                enabled INTEGER NOT NULL DEFAULT 1,
                last_fetched_at INTEGER,
                created_at INTEGER NOT NULL$extra
            )
        """.trimIndent()
    }

    private val CREATE_FEED_SOURCES_V8 = createFeedSources(V8_FEED_SOURCE_COLUMNS)

    private val V7_COLUMNS = listOf(
        "title_zh TEXT",
        "summary_zh TEXT",
        "zh_kind TEXT NOT NULL DEFAULT 'none'",
        "lang TEXT",
    )
    private val V7_ALTER_STATEMENTS = V7_COLUMNS.map { "ALTER TABLE recommendations ADD COLUMN $it" }

    private val V8_REC_COLUMNS = listOf(
        "brief_content TEXT",
        "brief_purpose TEXT",
        "brief_kind TEXT NOT NULL DEFAULT 'none'",
        "brief_version INTEGER NOT NULL DEFAULT 0",
        "brief_at INTEGER",
        "brief_model TEXT",
        "brief_attempts INTEGER NOT NULL DEFAULT 0",
        "dedupe_key TEXT",
    )
    private val V8_REC_ALTER_STATEMENTS =
        V8_REC_COLUMNS.map { "ALTER TABLE recommendations ADD COLUMN $it" }

    private val V8_INDEXES = listOf(
        "CREATE INDEX IF NOT EXISTS idx_recommendations_dedupe ON recommendations(dedupe_key)",
    )

    // ----- DB v9 划线高亮批注与离线正文快照 -----
    private val CREATE_ANNOTATIONS = """
        CREATE TABLE IF NOT EXISTS annotations (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            uuid TEXT NOT NULL UNIQUE,
            article_id INTEGER NOT NULL,
            quote TEXT NOT NULL,
            prefix TEXT NOT NULL DEFAULT '',
            suffix TEXT NOT NULL DEFAULT '',
            start_offset INTEGER NOT NULL DEFAULT -1,
            end_offset INTEGER NOT NULL DEFAULT -1,
            block_index INTEGER NOT NULL DEFAULT -1,
            content_hash TEXT NOT NULL DEFAULT '',
            text_rule_version INTEGER NOT NULL DEFAULT 1,
            color TEXT NOT NULL DEFAULT 'yellow',
            note TEXT NOT NULL DEFAULT '',
            revision INTEGER NOT NULL DEFAULT 1,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            FOREIGN KEY(article_id) REFERENCES articles(id) ON DELETE CASCADE
        )
    """.trimIndent()

    private val CREATE_ARTICLE_SNAPSHOTS = """
        CREATE TABLE IF NOT EXISTS article_snapshots (
            article_id INTEGER PRIMARY KEY,
            file_path TEXT NOT NULL,
            content_hash TEXT NOT NULL,
            text_rule_version INTEGER NOT NULL DEFAULT 1,
            saved_at INTEGER NOT NULL,
            byte_size INTEGER NOT NULL DEFAULT 0,
            FOREIGN KEY(article_id) REFERENCES articles(id) ON DELETE CASCADE
        )
    """.trimIndent()

    private val V9_INDEXES = listOf(
        "CREATE INDEX IF NOT EXISTS idx_annotations_article_pos ON annotations(article_id, start_offset, created_at)",
        "CREATE INDEX IF NOT EXISTS idx_annotations_article_created ON annotations(article_id, created_at, id)",
    )

    private val V9_STATEMENTS = listOf(
        CREATE_ANNOTATIONS,
        CREATE_ARTICLE_SNAPSHOTS,
    ) + V9_INDEXES

    private fun createRecommendations(extraColumns: List<String>) = """
        CREATE TABLE IF NOT EXISTS recommendations (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            source_id INTEGER NOT NULL,
            external_id TEXT NOT NULL,
            title TEXT NOT NULL,
            description TEXT,
            url TEXT NOT NULL,
            published_at INTEGER,
            match_tags TEXT NOT NULL DEFAULT '[]',
            ai_summary TEXT,
            is_read INTEGER NOT NULL DEFAULT 0,
            is_starred INTEGER NOT NULL DEFAULT 0,
            imported_to_library INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL,
            ${extraColumns.joinToString("") { "$it, " }}
            FOREIGN KEY(source_id) REFERENCES feed_sources(id)
        )
    """.trimIndent()

    private val CREATE_RECOMMENDATIONS = createRecommendations(V7_COLUMNS)
    private val CREATE_RECOMMENDATIONS_V8 = createRecommendations(V7_COLUMNS + V8_REC_COLUMNS)

    private val CREATE_TAG_WEIGHTS = """
        CREATE TABLE IF NOT EXISTS tag_weights (
            tag_name TEXT PRIMARY KEY,
            weight REAL NOT NULL DEFAULT 1.0,
            last_used_at INTEGER
        )
    """.trimIndent()

    private val V6_INDEXES = listOf(
        "CREATE UNIQUE INDEX IF NOT EXISTS idx_recommendations_external ON recommendations(external_id)",
        "CREATE INDEX IF NOT EXISTS idx_recommendations_source ON recommendations(source_id)",
        "CREATE INDEX IF NOT EXISTS idx_recommendations_is_read ON recommendations(is_read)",
    )

    val DEFAULT_ZH_FEED_SOURCES: List<DefaultFeedSource> = listOf(
        DefaultFeedSource(
            "量子位", "rss", "https://www.qbitai.com/feed",
            rhythm = "约每 3 小时 / 每日多更",
            note = "来源摘要仅 8–17 字，主要内容按「摘要缺失」诚实显示",
        ),
        DefaultFeedSource(
            "少数派", "rss", "https://sspai.com/feed",
            rhythm = "约每 6 小时 / 每日多更",
        ),
    )
    /** DB v8 新增内置源：arXiv 化学与材料（Atom，工作日公告日更，本地 matchTags 过滤） */
    val V8_SEED_FEED_SOURCES: List<DefaultFeedSource> = listOf(
        DefaultFeedSource(
            "arXiv 化学与材料", "atom",
            "https://rss.arxiv.org/atom/physics.chem-ph+cond-mat.mtrl-sci",
            rhythm = "每日一次（工作日公告）",
        ),
    )
    /** 中文预设源目录（供设置页「中文源目录」一键订阅，Stage 1A 实测通过后填入） */
    val ZH_CATALOG_FEED_SOURCES: List<DefaultFeedSource> = listOf(
        DefaultFeedSource(
            "Solidot", "rss", "https://www.solidot.org/index.rss",
            rhythm = "约每 3 小时 / 每日多更",
        ),
        DefaultFeedSource(
            "IT之家", "rss", "https://www.ithome.com/rss/",
            rhythm = "分钟级 / 每日多更（量大，偏消费电子）",
        ),
        DefaultFeedSource(
            "InfoQ 中文", "rss", "https://www.infoq.cn/feed",
            rhythm = "约每 3 小时 / 每日多更",
            note = "源端时区偏快，晚于当前不超过 1 天的日期会自动钳制",
        ),
        DefaultFeedSource(
            "爱范儿", "rss", "https://www.ifanr.com/feed",
            rhythm = "天级 / 每日约 4 条",
        ),
        DefaultFeedSource(
            "科学网新闻", "rss", "https://www.sciencenet.cn/xml/news-0.aspx?news=0",
            rhythm = "约每 3 小时 / 每日多更",
            note = "条目原文为 HTTP，点击将交外部浏览器打开",
        ),
    )
    /** 英文科研源目录（一键添加，默认关闭，用户按需订阅） */
    val EN_CATALOG_FEED_SOURCES: List<DefaultFeedSource> = listOf(
        DefaultFeedSource(
            "Phys.org 化学", "rss", "https://phys.org/rss-feed/chemistry-news/",
            rhythm = "约每 6 小时 / 每日多更",
        ),
        DefaultFeedSource(
            "Phys.org 纳米", "rss", "https://phys.org/rss-feed/nanotech-news/",
            rhythm = "约每 6 小时 / 每日多更",
        ),
    )

    private fun sqlString(value: String) = "'${value.replace("'", "''")}'"

    private fun seedSource(source: DefaultFeedSource): String =
        "INSERT OR IGNORE INTO feed_sources (name, type, url, enabled, created_at) " +
            "VALUES (${sqlString(source.name)}, ${sqlString(source.type)}, ${sqlString(source.url)}, " +
            "${if (source.defaultEnabled) 1 else 0}, CAST(strftime('%s','now') AS INTEGER) * 1000)"

    private val V6_SEED_SOURCES = DEFAULT_FEED_SOURCES.map(::seedSource)
    private val V7_SEED_SOURCES = DEFAULT_ZH_FEED_SOURCES.map(::seedSource)
    private val V8_SEED_SOURCES = V8_SEED_FEED_SOURCES.map(::seedSource)

    private fun recommendationStatements(
        createTable: String,
        createFeedSources: String = CREATE_FEED_SOURCES,
    ) = listOf(
        createFeedSources,
        createTable,
        CREATE_TAG_WEIGHTS,
    ) + V6_INDEXES + V6_SEED_SOURCES

    private val V2_ALTER_STATEMENTS = listOf(
        "ALTER TABLE articles ADD COLUMN is_read INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE articles ADD COLUMN is_starred INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE articles ADD COLUMN read_at INTEGER",
        "CREATE INDEX IF NOT EXISTS idx_articles_read ON articles(is_read)",
        "CREATE INDEX IF NOT EXISTS idx_articles_starred ON articles(is_starred)",
    )

    private val V4_ALTER_STATEMENTS = listOf(
        "ALTER TABLE summaries ADD COLUMN content_fingerprint TEXT NOT NULL DEFAULT ''",
    )

    private val V5_ALTER_STATEMENTS = listOf(
        "ALTER TABLE articles ADD COLUMN item_type TEXT NOT NULL DEFAULT 'article'",
        "ALTER TABLE articles ADD COLUMN local_file_path TEXT",
        "ALTER TABLE articles ADD COLUMN progress_percent INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE articles ADD COLUMN progress_page INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE articles ADD COLUMN progress_seconds INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE articles ADD COLUMN last_read_at INTEGER NOT NULL DEFAULT 0",
    )

    /** 全新安装：一次创建完整 v9 结构（25 列 recommendations / 9 列 feed_sources / 全量播种 + v9 两表） */
    fun createStatements(): List<String> =
        listOf(CREATE_FOLDERS, CREATE_ARTICLES) + ARTICLE_INDEXES + V3_STATEMENTS +
            recommendationStatements(CREATE_RECOMMENDATIONS_V8, CREATE_FEED_SOURCES_V8) +
            V8_INDEXES + V7_SEED_SOURCES + V8_SEED_SOURCES + V9_STATEMENTS

    /**
     * 升级迁移：按旧版本逐级补齐，只做新增（ALTER / CREATE IF NOT EXISTS），
     * 绝不含 DROP / DELETE / UPDATE 等破坏性语句，保证 v1.2（v2）数据完整保留。
     */
    fun upgradeStatements(oldVersion: Int, newVersion: Int): List<String> {
        if (oldVersion >= newVersion) return emptyList()
        val out = mutableListOf<String>()
        if (oldVersion < 2 && newVersion >= 2) {
            out.addAll(V2_ALTER_STATEMENTS)
        }
        if (oldVersion < 3 && newVersion >= 3) {
            // 仅升到 v3 时建真实历史结构（无 content_fingerprint），供逐级 3→4 执行 V4 ALTER；
            // 直接升到 v4 及以上则一次建齐含指纹列的新结构，避免重复列。
            out.addAll(v3Statements(includeFingerprint = newVersion >= 4))
        }
        // 仅从 v3 升级到 v4 时需要 ALTER；v2 及更早升级会直接按含 content_fingerprint 的新表结构创建 summaries
        if (oldVersion >= 3 && oldVersion < 4 && newVersion >= 4) {
            out.addAll(V4_ALTER_STATEMENTS)
        }
        // v5：articles 统一资料类型与进度字段；v2/v3 升级到 v5 同样只需 ALTER ADD COLUMN（无重复列、无破坏）
        if (oldVersion < 5 && newVersion >= 5) {
            out.addAll(V5_ALTER_STATEMENTS)
        }
        val directV8 = oldVersion < 6 && newVersion >= 8
        // v6：每日推荐三张新表与索引 + 3 个预置公开科研源（纯增量 CREATE IF NOT EXISTS / INSERT OR IGNORE）
        if (oldVersion < 6 && newVersion >= 6) {
            // 单独升级到 v6/v7 时保留当时的列结构；目标为 v8 时直接一次性建齐，零重复 ALTER。
            val table = when {
                newVersion >= 8 -> CREATE_RECOMMENDATIONS_V8
                newVersion >= 7 -> CREATE_RECOMMENDATIONS
                else -> createRecommendations(emptyList())
            }
            val feedTable = if (newVersion >= 8) CREATE_FEED_SOURCES_V8 else CREATE_FEED_SOURCES
            out.addAll(recommendationStatements(table, feedTable))
            if (newVersion >= 8) {
                out.addAll(V8_INDEXES)
                out.addAll(V7_SEED_SOURCES)
                out.addAll(V8_SEED_SOURCES)
            }
        }
        if (!directV8 && oldVersion == 6 && newVersion >= 7) {
            out.addAll(V7_ALTER_STATEMENTS)
        }
        if (!directV8 && oldVersion < 7 && newVersion >= 7) {
            out.addAll(V7_SEED_SOURCES)
        }
        // v8：仅从 v6/v7 升级需要 ALTER；v7→v8 绝不重插 v6/v7 预置源，尊重用户已删除/停用的旧源。
        if (oldVersion in 6..7 && newVersion >= 8) {
            out.addAll(V8_FEED_SOURCE_ALTER_STATEMENTS)
            out.addAll(V8_REC_ALTER_STATEMENTS)
            out.addAll(V8_INDEXES)
            out.addAll(V8_SEED_SOURCES)
        }
        if (oldVersion < 9 && newVersion >= 9) {
            out.addAll(V9_STATEMENTS)
        }
        return out
    }
}
