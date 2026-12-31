package com.xinzhishi.app.data

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendManagerTest {
    @Test fun batchedTranslationDoesNotRepeatAndRejectsPartialRows() = runBlocking {
        val store = FakeStore()
        store.addFeedSource("arXiv", "arxiv", "https://export.arxiv.org/api/query", 0)
        var calls = 0
        val manager = RecommendManager(store, fakeFetcher(), translateTitles = { titles ->
            calls++
            assertEquals(2, titles.size)
            """[{"id":1,"titleZh":"第二篇译文"},{"id":0,"titleZh":""}]"""
        })
        assertEquals(2, manager.refreshEnabled().added)
        assertEquals(0, manager.refreshEnabled().added)
        assertEquals(1, calls)
        assertEquals(RecommendZhKind.RULE, store.recommendations[0].zhKind)
        assertEquals(RecommendZhKind.AI, store.recommendations[1].zhKind)
        assertEquals("第二篇译文", store.recommendations[1].titleZh)
    }

    @Test fun overlappingRefreshesShareTheDatabaseTranslationCache() = runBlocking {
        val store = FakeStore()
        store.addFeedSource("RSS", "rss", "https://example.org/feed", 0)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val rss = buildString {
            append("<rss><channel>")
            repeat(25) { append("<item><title>Battery $it</title><link>https://example.org/$it</link></item>") }
            append("</channel></rss>")
        }.toByteArray()
        fun manager() = RecommendManager(store, FeedFetcher { _, _ -> rss }, translateTitles = { titles ->
            assertEquals(20, titles.size)
            calls.incrementAndGet()
            titles.indices.joinToString(prefix = "[", postfix = "]") { """{"id":$it,"titleZh":"电池 $it"}""" }
        })
        val first = async { manager().refreshEnabled() }
        val second = async { manager().refreshEnabled() }
        assertEquals(20, first.await().added + second.await().added)
        assertEquals(1, calls.get())
        assertTrue(store.recommendations.all { it.zhKind == RecommendZhKind.AI })
    }

    @Test fun boundedConcurrencyAndFailedAi() = runBlocking {
        val store = FakeStore()
        repeat(6) { store.addFeedSource("测试$it", "rss", "https://example.org/$it", 0) }
        val running = java.util.concurrent.atomic.AtomicInteger()
        val peak = java.util.concurrent.atomic.AtomicInteger()
        val latch = java.util.concurrent.CountDownLatch(3)
        val manager = RecommendManager(store, FeedFetcher { url, _ ->
            val current = running.incrementAndGet()
            peak.updateAndGet { maxOf(it, current) }
            latch.countDown()
            latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
            running.decrementAndGet()
            "<rss><channel><item><title>Battery</title><link>$url</link></item></channel></rss>".toByteArray()
        }, translateTitles = { error("test failure") })
        assertEquals(6, manager.refreshEnabled().added)
        assertEquals(3, peak.get())
        assertTrue(store.recommendations.all { it.zhKind == RecommendZhKind.RULE })
    }

    private class FakeStore : RecommendStore {
        val sources = ArrayList<FeedSource>()
        val recommendations = ArrayList<Recommendation>()
        val tagWeights = ArrayList<TagWeight>()
        val articles = ArrayList<Article>()
        var tagStats: List<ArticleTagStat> = emptyList()
        var dataGeneration = 0L
        var afterStatsRead: () -> Unit = {}
        var afterRecommendationRead: () -> Unit = {}
        private var nextSourceId = 1L
        private var nextRecId = 1L
        private var nextArticleId = 1L

        /** 模拟仓库 clearAllData：清空推荐/标签权重/文章并递增推荐数据代次（保留推荐源配置） */
        fun clearAllDataForTest() {
            dataGeneration++
            recommendations.clear()
            tagWeights.clear()
            articles.clear()
            tagStats = emptyList()
        }

        /** 模拟仓库按收藏库中同 URL 文章是否真实存在同步推荐标记（读取入口自愈 + 删除/撤销同步） */
        fun syncImportedFlags(url: String? = null) {
            for (i in recommendations.indices) {
                val rec = recommendations[i]
                if (url != null && rec.url != url) continue
                val desired = articles.any { it.url == rec.url }
                if (rec.importedToLibrary != desired) {
                    recommendations[i] = rec.copy(importedToLibrary = desired)
                }
            }
        }

        /** 模拟仓库 deleteArticleWithUndo/deleteArticle：删除文章并同步同 URL 推荐标记 */
        fun deleteArticleByUrl(url: String): Boolean {
            val removed = articles.removeAll { it.url == url }
            if (removed) syncImportedFlags(url)
            return removed
        }

        /** 模拟仓库 restoreDeleted（撤销删除）：恢复文章并同步恢复同 URL 推荐标记 */
        fun restoreArticle(article: Article) {
            if (articles.none { it.id == article.id || it.url == article.url }) articles.add(article)
            syncImportedFlags(article.url)
        }

        fun seedDefaultSources() {
            for (default in DatabaseSchema.DEFAULT_FEED_SOURCES) {
                addFeedSource(default.name, default.type, default.url, 1000L)
            }
        }

        override fun listFeedSources(): List<FeedSource> = sources.toList()

        override fun addFeedSource(name: String, type: String, url: String, nowMs: Long): FeedSource {
            sources.firstOrNull { it.url.equals(url, ignoreCase = true) }?.let { return it }
            val source = FeedSource(nextSourceId++, name, type, url, true, null, nowMs)
            sources.add(source)
            return source
        }

        override fun updateFeedSourceEnabled(id: Long, enabled: Boolean): Boolean {
            val idx = sources.indexOfFirst { it.id == id }
            if (idx < 0) return false
            sources[idx] = sources[idx].copy(enabled = enabled)
            return true
        }

        override fun updateFeedSourceLastFetched(id: Long, fetchedAt: Long): Boolean {
            val idx = sources.indexOfFirst { it.id == id }
            if (idx < 0) return false
            sources[idx] = sources[idx].copy(lastFetchedAt = fetchedAt)
            return true
        }

        override fun deleteCustomFeedSource(id: Long): Boolean {
            val source = sources.firstOrNull { it.id == id } ?: return false
            if (!source.isCustom) return false
            sources.remove(source)
            recommendations.removeAll { it.sourceId == id }
            return true
        }

        @Synchronized
        override fun recommendationExists(externalId: String): Boolean =
            recommendations.any { it.externalId == externalId }

        override fun getRecommendation(id: Long): Recommendation? {
            syncImportedFlags()
            return recommendations.firstOrNull { it.id == id }.also { afterRecommendationRead() }
        }

        override fun listRecommendations(sourceType: String?): List<Recommendation> {
            syncImportedFlags()
            val type = sourceType?.trim()?.lowercase().orEmpty()
            val filtered = when {
                type.isEmpty() || type == "all" -> recommendations
                type == "rss" -> recommendations.filter { it.sourceType == "rss" || it.sourceType == "atom" }
                else -> recommendations.filter { it.sourceType == type }
            }
            return filtered.sortedWith(
                compareByDescending<Recommendation> { it.publishedAt ?: it.createdAt }.thenByDescending { it.id },
            )
        }

        override fun insertRecommendation(rec: Recommendation): Long {
            if (recommendationExists(rec.externalId)) return -1L
            val source = sources.firstOrNull { it.id == rec.sourceId }
            val stored = rec.copy(
                id = nextRecId++,
                sourceName = source?.name ?: rec.sourceName,
                sourceType = source?.type ?: rec.sourceType,
            )
            recommendations.add(stored)
            return stored.id
        }

        override fun setRecommendationRead(id: Long, read: Boolean): Boolean {
            val idx = recommendations.indexOfFirst { it.id == id }
            if (idx < 0) return false
            recommendations[idx] = recommendations[idx].copy(isRead = read)
            return true
        }

        override fun setRecommendationStarred(id: Long, starred: Boolean): Boolean {
            val idx = recommendations.indexOfFirst { it.id == id }
            if (idx < 0) return false
            recommendations[idx] = recommendations[idx].copy(isStarred = starred)
            return true
        }

        override fun setRecommendationAiSummary(id: Long, summary: String): Boolean {
            val idx = recommendations.indexOfFirst { it.id == id }
            if (idx < 0) return false
            recommendations[idx] = recommendations[idx].copy(aiSummary = summary)
            return true
        }

        override fun listArticleTagStats(): List<ArticleTagStat> = tagStats.also { afterStatsRead() }

        override fun replaceTagWeightsIfCurrent(expectedGeneration: Long, weights: List<TagWeight>): Boolean {
            if (dataGeneration != expectedGeneration) return false
            tagWeights.clear()
            tagWeights.addAll(weights)
            return true
        }

        override fun listTagWeights(): List<TagWeight> = tagWeights.toList()

        override fun recommendDataGeneration(): Long = dataGeneration

        @Synchronized
        override fun writeRecommendationsForSource(
            expectedGeneration: Long,
            sourceId: Long,
            nowMs: Long,
            items: List<Recommendation>,
        ): RecommendWriteOutcome {
            if (dataGeneration != expectedGeneration) return RecommendWriteOutcome(0, skipped = true)
            val idx = sources.indexOfFirst { it.id == sourceId && it.enabled }
            if (idx < 0) return RecommendWriteOutcome(0, skipped = true)
            var added = 0
            for (rec in items) {
                if (recommendationExists(rec.externalId)) continue
                if (!rec.dedupeKey.isNullOrBlank() && recommendations.any { it.dedupeKey == rec.dedupeKey }) continue
                val stored = rec.copy(
                    id = nextRecId++,
                    sourceId = sourceId,
                    sourceName = sources[idx].name,
                    sourceType = sources[idx].type,
                )
                recommendations.add(stored)
                added++
            }
            sources[idx] = sources[idx].copy(
                lastFetchedAt = nowMs, lastAttemptAt = nowMs, lastError = null,
            )
            return RecommendWriteOutcome(added, skipped = false)
        }

        override fun recordSourceAttempt(
            expectedGeneration: Long,
            sourceId: Long,
            attemptAt: Long,
            errorEncoded: String?,
        ): Boolean {
            if (dataGeneration != expectedGeneration) return false
            val idx = sources.indexOfFirst { it.id == sourceId }
            if (idx < 0) return false
            sources[idx] = if (errorEncoded == null) {
                sources[idx].copy(lastAttemptAt = attemptAt, lastFetchedAt = attemptAt, lastError = null)
            } else {
                sources[idx].copy(lastAttemptAt = attemptAt, lastError = errorEncoded)
            }
            return true
        }

        override fun listPendingBriefs(limit: Int): List<Recommendation> =
            recommendations
                .filter {
                    it.briefKind in setOf(RecommendBriefKind.EXTRACT, RecommendBriefKind.NATIVE) &&
                        it.briefAttempts < RecommendBrief.MAX_AUTO_ATTEMPTS &&
                        it.briefContent != null
                }
                .sortedWith(
                    compareByDescending<Recommendation> { it.publishedAt ?: it.createdAt }.thenByDescending { it.id },
                )
                .take(limit)

        override fun updateRecommendationBriefIfCurrent(
            expectedGeneration: Long,
            id: Long,
            externalId: String,
            content: String,
            purpose: String?,
            titleZh: String?,
            model: String?,
            atMs: Long,
        ): Boolean {
            if (dataGeneration != expectedGeneration) return false
            val idx = recommendations.indexOfFirst { it.id == id && it.externalId == externalId }
            if (idx < 0) return false
            val cur = recommendations[idx]
            val updated = cur.copy(
                briefContent = content,
                briefPurpose = purpose,
                briefKind = RecommendBriefKind.AI,
                briefVersion = RecommendBrief.VERSION,
                briefAt = atMs,
                briefModel = model,
                briefAttempts = 0,
                titleZh = titleZh ?: cur.titleZh,
                zhKind = if (titleZh != null && cur.zhKind != RecommendZhKind.NATIVE && cur.lang != "zh") {
                    RecommendZhKind.AI
                } else {
                    cur.zhKind
                },
            )
            recommendations[idx] = updated
            return true
        }

        override fun markBriefAttemptIfCurrent(expectedGeneration: Long, id: Long, externalId: String): Boolean {
            if (dataGeneration != expectedGeneration) return false
            val idx = recommendations.indexOfFirst {
                it.id == id && it.externalId == externalId && it.briefKind != RecommendBriefKind.AI
            }
            if (idx < 0) return false
            recommendations[idx] = recommendations[idx].copy(briefAttempts = recommendations[idx].briefAttempts + 1)
            return true
        }

        override fun resetRecommendationBriefAttempts(expectedGeneration: Long, id: Long, externalId: String): Boolean {
            if (dataGeneration != expectedGeneration) return false
            val idx = recommendations.indexOfFirst { it.id == id && it.externalId == externalId }
            if (idx < 0) return false
            recommendations[idx] = recommendations[idx].copy(briefAttempts = 0)
            return true
        }

        override fun latestItemAtBySource(): Map<Long, Long> {
            val out = HashMap<Long, Long>()
            for (rec in recommendations) {
                val at = rec.publishedAt ?: rec.createdAt
                val old = out[rec.sourceId]
                if (old == null || at > old) out[rec.sourceId] = at
            }
            return out
        }

        override fun importRecommendationToLibrary(
            expectedGeneration: Long,
            rec: Recommendation,
            sourceLabel: String,
            nowMs: Long,
        ): RecommendationImportOutcome {
            val rejected = RecommendationImportOutcome(null, false, false)
            if (expectedGeneration != dataGeneration || sources.none { it.id == rec.sourceId }) return rejected
            val idx = recommendations.indexOfFirst { it.id == rec.id && it.url == rec.url && it.sourceId == rec.sourceId }
            val fresh = recommendations.getOrNull(idx) ?: return rejected
            val existing = articles.firstOrNull { it.url == fresh.url }
            if (existing != null) {
                if (!fresh.importedToLibrary) {
                    recommendations[idx] = fresh.copy(importedToLibrary = true)
                }
                return RecommendationImportOutcome(existing, alreadyInLibrary = true, alreadyImported = fresh.importedToLibrary)
            }
            val article = Article(
                id = nextArticleId++,
                url = fresh.url,
                title = fresh.title,
                account = sourceLabel,
                publishTime = fresh.publishedAt,
                coverPath = null,
                summary = when (fresh.briefKind) {
                    RecommendBriefKind.AI -> fresh.briefContent?.takeIf { it.isNotBlank() }?.let { c ->
                        fresh.briefPurpose?.takeIf { it.isNotBlank() }?.let { p -> "$c\n目的：$p" } ?: c
                    } ?: fresh.description
                    RecommendBriefKind.NATIVE -> fresh.briefContent?.takeIf { it.isNotBlank() } ?: fresh.description
                    else -> fresh.description
                },
                tags = fresh.matchTags,
                folderId = 1L,
                createdAt = nowMs,
                isRead = false,
                isStarred = false,
                itemType = ItemType.ARTICLE.key,
            )
            articles.add(article)
            recommendations[idx] = fresh.copy(importedToLibrary = true)
            return RecommendationImportOutcome(article, alreadyInLibrary = false, alreadyImported = fresh.importedToLibrary)
        }
    }

    private val arxivFixture = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <title>arXiv Query</title>
          <entry>
            <id>http://arxiv.org/abs/2612.00001v1</id>
            <title>Lithium sulfur battery with high capacity</title>
            <published>2026-12-01T00:00:00Z</published>
            <link href="https://arxiv.org/abs/2612.00001v1" rel="alternate"/>
            <summary>Electrochemistry study of lithium sulfur battery cathodes.</summary>
          </entry>
          <entry>
            <id>http://arxiv.org/abs/2612.00002v2</id>
            <title>Molecular dynamics of solid electrolyte interfaces</title>
            <published>2026-12-02T00:00:00Z</published>
            <link href="https://arxiv.org/abs/2612.00002v2" rel="alternate"/>
            <summary>Interface transport in solid electrolyte for batteries.</summary>
          </entry>
        </feed>
    """.trimIndent()

    private val crossrefFixture = """
        {
          "message": {
            "items": [
              {
                "DOI": "10.1000/cr-1",
                "title": ["Cross-validated cathode materials"],
                "abstract": "<jats:p>Electrochemical study of battery materials.</jats:p>",
                "URL": "https://doi.org/10.1000/cr-1",
                "issued": {"date-parts": [[2026, 11, 20]]}
              }
            ]
          }
        }
    """.trimIndent()

    private fun fakeFetcher(
        captured: MutableList<String>? = null,
    ): FeedFetcher = FeedFetcher { url, _ ->
        captured?.let { synchronized(it) { it.add(url) } }
        when {
            url.contains("export.arxiv.org") -> arxivFixture.toByteArray(Charsets.UTF_8)
            url.contains("api.crossref.org") -> crossrefFixture.toByteArray(Charsets.UTF_8)
            url.contains("api.openalex.org") -> null // 模拟网络失败/限流，应诚实计入失败
            else -> null
        }
    }

    @Test
    fun computesTagWeightsWithReadStarBonusAndFallback() {
        val store = FakeStore()
        val manager = RecommendManager(store = store, fetcher = fakeFetcher(), clock = { 5000L })
        store.tagStats = listOf(
            ArticleTagStat(listOf("battery", "electrochemistry"), isRead = true, isStarred = false),
            ArticleTagStat(listOf("Battery", "DFT"), isRead = false, isStarred = true),
            ArticleTagStat(listOf("electrochemistry"), isRead = false, isStarred = false),
            ArticleTagStat(listOf("  "), isRead = true, isStarred = true),
        )
        val weights = manager.computeTagWeights(store.tagStats)
        // battery: (1+0.5)+(1+1.0)=3.5；electrochemistry: 1.5+1.0=2.5；DFT: 2.0
        assertEquals(listOf("battery", "electrochemistry", "DFT"), weights.keys.toList())
        assertEquals(3.5, weights["battery"]!!, 1e-9)
        assertEquals(2.5, weights["electrochemistry"]!!, 1e-9)
        assertEquals(2.0, weights["DFT"]!!, 1e-9)

        val stored = manager.updateTagWeights(1234L)
        assertEquals(3, stored.size)
        assertEquals(listOf("battery", "electrochemistry", "DFT"), store.tagWeights.map { it.tagName })
        assertTrue(store.tagWeights.all { it.lastUsedAt == 1234L })
        assertEquals(listOf("battery", "electrochemistry", "DFT"), manager.activeInterestTags())

        // 库内暂无标签 → 回退温和默认科研词
        store.tagStats = emptyList()
        val fallback = manager.computeTagWeights(emptyList())
        assertEquals(listOf("battery", "electrochemistry", "materials"), fallback.keys.toList())
        assertTrue(fallback.values.all { it == 1.0 })
        manager.updateTagWeights(2000L)
        assertEquals(listOf("battery", "electrochemistry", "materials"), store.tagWeights.map { it.tagName })
        assertEquals(listOf("battery", "electrochemistry", "materials"), manager.activeInterestTags())

        // 设置关注关键词覆盖优先于标签权重
        val overrideManager = RecommendManager(
            store = store,
            fetcher = fakeFetcher(),
            keywordsOverride = { "锂硫电池, electrochemistry" },
        )
        assertEquals(listOf("锂硫电池", "electrochemistry"), overrideManager.activeInterestTags())
        assertEquals(listOf("battery", "electrochemistry", "materials"), overrideManager.activeInterestTags(overrideRaw = "   "))
    }

    @Test
    fun refreshDeduplicatesByExternalIdAndReportsPartialFailuresHonestly() = runBlocking {
        val store = FakeStore()
        store.seedDefaultSources()
        store.tagStats = listOf(
            ArticleTagStat(listOf("锂硫电池", "电化学", "materials"), isRead = true, isStarred = true),
        )
        val urls = ArrayList<String>()
        var now = 10_000L
        val manager = RecommendManager(
            store = store,
            fetcher = fakeFetcher(urls),
            clock = { now },
        )
        val first = manager.refreshEnabled()
        assertEquals(3, first.added)
        assertEquals(3, first.fetched)
        assertEquals(2, first.succeededSources)
        assertEquals(1, first.failedSources)
        assertEquals(1, first.errors.size)
        assertTrue(first.errors[0].contains("OpenAlex"))
        assertTrue(first.message.contains("已更新 3 条推荐"))
        assertTrue(first.message.contains("OpenAlex"))
        assertEquals(MessageKind.WARNING, first.kind)
        assertEquals(3, store.recommendations.size)

        // 请求 URL 全部包含来自标签映射的英文检索词
        val arxivUrl = urls.first { it.contains("export.arxiv.org") }
        assertTrue(arxivUrl.contains("lithium%20sulfur%20battery"))
        assertTrue(arxivUrl.contains("electrochemistry"))
        assertTrue(urls.any { it.contains("api.openalex.org") })
        assertTrue(urls.any { it.contains("api.crossref.org") })

        // external_id 各不相同；AI 摘要未配置时保持 null（不伪造）；已匹配关注标签
        assertEquals(
            setOf("http://arxiv.org/abs/2612.00001v1", "http://arxiv.org/abs/2612.00002v2", "10.1000/cr-1"),
            store.recommendations.map { it.externalId }.toSet(),
        )
        assertTrue(store.recommendations.all { it.aiSummary == null })
        assertTrue(store.recommendations.all { it.importedToLibrary.not() })
        val arxivRec = store.recommendations.first { it.externalId.contains("2612.00001") }
        assertTrue(arxivRec.matchTags.contains("锂硫电池"))
        assertTrue(arxivRec.matchTags.contains("电化学"))
        assertEquals("arXiv", arxivRec.sourceName)
        assertEquals("https://arxiv.org/abs/2612.00001v1", arxivRec.url)
        // 成功来源更新 lastFetchedAt，失败来源保持 null
        val arxivSource = store.sources.first { it.type == "arxiv" }
        val openAlexSource = store.sources.first { it.type == "openalex" }
        assertEquals(now, arxivSource.lastFetchedAt)
        assertNull(openAlexSource.lastFetchedAt)

        // 第二次刷新：同一批 external_id 全部去重，不插重复行
        now = 20_000L
        val second = manager.refreshEnabled()
        assertEquals(0, second.added)
        assertEquals(3, store.recommendations.size)
        assertEquals(2, second.succeededSources)
        assertEquals(1, second.failedSources)
        assertTrue(second.message.startsWith("刷新完成，暂无新增"))
        assertTrue(second.message.contains("OpenAlex"))
        assertEquals(MessageKind.WARNING, second.kind)
        assertEquals(now, store.sources.first { it.type == "arxiv" }.lastFetchedAt)
        assertNull(store.sources.first { it.type == "openalex" }.lastFetchedAt)

        // 无启用来源时诚实提示
        store.sources.forEach { store.updateFeedSourceEnabled(it.id, false) }
        val none = manager.refreshEnabled()
        assertEquals(0, none.added)
        assertEquals("没有启用的推荐源，请先在设置中启用", none.message)
        assertEquals(MessageKind.WARNING, none.kind)
    }

    @Test
    fun refreshUsesKeywordOverrideAndDeduplicatesWithinBatch() = runBlocking {
        val store = FakeStore()
        store.seedDefaultSources()
        val duplicateArxiv = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>arXiv Query</title>
              <entry>
                <id>http://arxiv.org/abs/2612.11111v1</id>
                <title>Perovskite solar cell stability</title>
                <published>2026-12-05T00:00:00Z</published>
                <link href="https://arxiv.org/abs/2612.11111v1" rel="alternate"/>
                <summary>Perovskite materials stability study.</summary>
              </entry>
              <entry>
                <id>http://arxiv.org/abs/2612.11111v1</id>
                <title>Perovskite solar cell stability (duplicate in batch)</title>
                <published>2026-12-05T00:00:00Z</published>
                <link href="https://arxiv.org/abs/2612.11111v1" rel="alternate"/>
                <summary>Duplicate entry.</summary>
              </entry>
            </feed>
        """.trimIndent()
        val urls = ArrayList<String>()
        val fetcher = FeedFetcher { url, _ ->
            urls.add(url)
            if (url.contains("export.arxiv.org")) duplicateArxiv.toByteArray(Charsets.UTF_8) else null
        }
        val manager = RecommendManager(
            store = store,
            fetcher = fetcher,
            keywordsOverride = { "perovskite" },
            clock = { 30_000L },
        )
        // 只启用 arXiv
        store.sources.forEach { store.updateFeedSourceEnabled(it.id, it.type == "arxiv") }
        val result = manager.refreshEnabled()
        assertEquals(1, result.added)
        assertEquals(1, result.succeededSources)
        assertEquals(0, result.failedSources)
        assertEquals(1, store.recommendations.size)
        assertTrue(urls.first().contains("perovskite"))
        assertTrue(store.recommendations[0].matchTags.contains("perovskite"))
        assertEquals("已更新 1 条推荐", result.message)
        assertEquals(MessageKind.SUCCESS, result.kind)
    }

    @Test
    fun importToLibraryIsIdempotent() = runBlocking {
        val store = FakeStore()
        store.seedDefaultSources()
        store.tagStats = listOf(ArticleTagStat(listOf("锂硫电池"), isRead = false, isStarred = false))
        val manager = RecommendManager(store = store, fetcher = fakeFetcher(), clock = { 40_000L })
        manager.refreshEnabled()
        val rec = store.recommendations.first { it.externalId.contains("2612.00001") }
        assertFalse(rec.importedToLibrary)

        val first = manager.importToLibrary(rec.id, now = 40_001L)
        assertTrue(first.inserted)
        assertFalse(first.alreadyInLibrary)
        assertNotNull(first.article)
        assertEquals("推荐 · arXiv", first.article!!.account)
        assertEquals(ItemType.ARTICLE.key, first.article!!.itemType)
        assertEquals(rec.url, first.article!!.url)
        assertEquals(rec.title, first.article!!.title)
        assertEquals(rec.description, first.article!!.summary)
        assertEquals(rec.matchTags, first.article!!.tags)
        assertTrue(first.message.startsWith("已转入收藏"))
        assertEquals(MessageKind.SUCCESS, first.kind)
        assertEquals(1, store.articles.size)
        assertTrue(store.getRecommendation(rec.id)!!.importedToLibrary)

        // 幂等：再次点击不重复插入文章，直接返回已收藏
        val second = manager.importToLibrary(rec.id, now = 40_002L)
        assertFalse(second.inserted)
        assertTrue(second.alreadyInLibrary)
        assertEquals("已收藏过，无需重复转入", second.message)
        assertEquals(1, store.articles.size)
        assertEquals(1, store.recommendations.count { it.url == rec.url })

        // 同 external_id 重复插入被存储层拒绝
        assertEquals(-1L, store.insertRecommendation(rec.copy(id = 0L)))
        // 不存在的推荐诚实报错
        val missing = manager.importToLibrary(9999L)
        assertEquals("推荐不存在", missing.message)
        assertEquals(MessageKind.ERROR, missing.kind)
    }

    @Test
    fun importWhenUrlAlreadyInLibraryMarksStarredAsImportedWithoutDuplicateArticle() = runBlocking {
        val store = FakeStore()
        store.seedDefaultSources()
        val existingArticle = Article(
            id = 77L,
            url = "https://arxiv.org/abs/2612.00001v1",
            title = "已有收藏",
            account = "旧来源",
            publishTime = null,
            coverPath = null,
            summary = "旧摘要",
            tags = listOf("旧标签"),
            folderId = 1L,
            createdAt = 1L,
        )
        store.articles.add(existingArticle)
        val recId = store.insertRecommendation(
            Recommendation(
                id = 0,
                sourceId = store.sources.first { it.type == "arxiv" }.id,
                externalId = "http://arxiv.org/abs/2612.00001v1",
                title = "推荐标题",
                description = "推荐摘要",
                url = "https://arxiv.org/abs/2612.00001v1",
                publishedAt = 12345L,
                matchTags = listOf("锂硫电池"),
                aiSummary = null,
                isRead = false,
                isStarred = false,
                importedToLibrary = false,
                createdAt = 5L,
            ),
        )
        assertTrue(recId > 0)
        val manager = RecommendManager(store = store, fetcher = fakeFetcher(), clock = { 50_000L })
        // 读取入口按同 URL 文章真实存在同步：已存在收藏文章 → 立即识别为已收藏
        assertTrue(store.getRecommendation(recId)!!.importedToLibrary)
        val result = manager.importToLibrary(recId, now = 50_001L)
        assertFalse(result.inserted)
        assertTrue(result.alreadyInLibrary)
        assertEquals("已收藏过，无需重复转入", result.message)
        assertEquals(MessageKind.INFO, result.kind)
        assertEquals(1, store.articles.size)
        assertEquals(77L, result.article!!.id)
        assertEquals("旧来源", result.article!!.account)
        assertTrue(store.getRecommendation(recId)!!.importedToLibrary)
        // 再次点击：已收藏幂等
        val again = manager.importToLibrary(recId)
        assertEquals("已收藏过，无需重复转入", again.message)
        assertEquals(1, store.articles.size)

        // 不安全 URL 的推荐拒绝转入收藏
        val badId = store.insertRecommendation(
            Recommendation(
                id = 0,
                sourceId = store.sources.first().id,
                externalId = "bad-1",
                title = "恶意链接",
                description = "",
                url = "javascript:alert(1)",
                publishedAt = null,
                matchTags = emptyList(),
                aiSummary = null,
                isRead = false,
                isStarred = false,
                importedToLibrary = false,
                createdAt = 6L,
            ),
        )
        val bad = manager.importToLibrary(badId)
        assertEquals("链接不安全，已拒绝转入收藏", bad.message)
        assertEquals(MessageKind.ERROR, bad.kind)
        assertEquals(1, store.articles.size)
    }

    @Test
    fun customSourceValidationAndDeletion() {
        val store = FakeStore()
        store.seedDefaultSources()
        val manager = RecommendManager(store = store, fetcher = fakeFetcher(), clock = { 60_000L })

        // P2-3：仅允许 https://；任何 http:// 明确提示禁用明文 HTTP
        for (httpUrl in listOf("http://example.com/feed.xml", "HTTP://Example.com/feed.xml", "http://127.0.0.1/feed.xml")) {
            val result = manager.addCustomSource("明文源", httpUrl)
            assertTrue("应拒绝 $httpUrl", result is AddFeedSourceResult.Invalid)
            assertEquals(
                "本应用禁用明文 HTTP，请使用 HTTPS 地址",
                (result as AddFeedSourceResult.Invalid).message,
            )
        }

        // 内网/本地/非法协议地址全部被拒
        val badUrls = listOf(
            "https://127.0.0.1/feed.xml",
            "https://localhost/feed.xml",
            "https://192.168.1.5/feed.xml",
            "https://10.0.0.2/feed.xml",
            "https://[2001:db8::1]/feed.xml",
            "javascript:alert(1)",
            "file:///etc/passwd",
            "content://com.example/feed",
            "ftp://example.com/feed.xml",
            "",
        )
        for (url in badUrls) {
            val result = manager.addCustomSource("坏源", url)
            assertTrue("应拒绝 $url", result is AddFeedSourceResult.Invalid)
            val message = (result as AddFeedSourceResult.Invalid).message
            assertTrue("错误信息应说明原因: $message", message.contains("https") || message.contains("RSS") || message.contains("地址"))
        }
        assertTrue(manager.addCustomSource("  ", "https://example.com/feed.xml") is AddFeedSourceResult.Invalid)

        // 合法 URL 添加成功（RSS 类型）
        val ok = manager.addCustomSource("ScienceDaily 能源", "https://example.com/feed.xml", now = 61_000L)
        assertTrue(ok is AddFeedSourceResult.Success)
        val source = (ok as AddFeedSourceResult.Success).source
        assertEquals("ScienceDaily 能源", source.name)
        assertEquals("rss", source.type)
        assertEquals("https://example.com/feed.xml", source.url)
        assertTrue(source.enabled)
        assertTrue(source.isCustom)
        assertEquals(61_000L, source.createdAt)

        // 重复 URL 被拒
        val dup = manager.addCustomSource("重复", "https://example.com/feed.xml")
        assertTrue(dup is AddFeedSourceResult.Invalid)
        assertEquals("该推荐源已存在", (dup as AddFeedSourceResult.Invalid).message)

        // Atom 源识别
        val atom = manager.addCustomSource("Atom 源", "https://example.com/atom.xml")
        assertTrue(atom is AddFeedSourceResult.Success)
        assertEquals("atom", (atom as AddFeedSourceResult.Success).source.type)

        // 自定义源可删除；预置源不可删除
        val arxiv = store.sources.first { it.type == "arxiv" }
        assertFalse(manager.deleteCustomSource(arxiv.id))
        assertTrue(store.sources.any { it.id == arxiv.id })
        assertTrue(manager.deleteCustomSource(source.id))
        assertFalse(store.sources.any { it.id == source.id })
        assertTrue(manager.deleteCustomSource(source.id).not())
    }

    @Test
    fun deletingImportedArticleResetsRecommendationAndAllowsReimport() = runBlocking {
        val store = FakeStore()
        store.seedDefaultSources()
        store.tagStats = listOf(ArticleTagStat(listOf("锂硫电池"), isRead = false, isStarred = false))
        val manager = RecommendManager(store = store, fetcher = fakeFetcher(), clock = { 80_000L })
        manager.refreshEnabled()
        val rec = store.recommendations.first { it.externalId.contains("2612.00001") }
        val first = manager.importToLibrary(rec.id, now = 80_001L)
        assertTrue(first.inserted)
        assertEquals(1, store.articles.size)
        assertTrue(store.getRecommendation(rec.id)!!.importedToLibrary)

        // 删除已导入的收藏文章 → 推荐记录 imported_to_library 复位为 0
        assertTrue(store.deleteArticleByUrl(rec.url))
        assertEquals(0, store.articles.size)
        assertFalse(store.getRecommendation(rec.id)!!.importedToLibrary)

        // 可再次成功转入收藏
        val again = manager.importToLibrary(rec.id, now = 80_002L)
        assertTrue(again.inserted)
        assertEquals(1, store.articles.size)
        assertTrue(store.getRecommendation(rec.id)!!.importedToLibrary)
        assertEquals("推荐 · arXiv", again.article!!.account)
    }

    @Test
    fun staleImportedFlagWithoutArticleAllowsReimport() = runBlocking {
        val store = FakeStore()
        store.seedDefaultSources()
        val recId = store.insertRecommendation(
            Recommendation(
                id = 0,
                sourceId = store.sources.first().id,
                externalId = "stale-1",
                title = "Stale flag paper",
                description = "Stale flag test",
                url = "https://arxiv.org/abs/2612.77777v1",
                publishedAt = 100L,
                matchTags = emptyList(),
                aiSummary = null,
                isRead = false,
                isStarred = false,
                importedToLibrary = true,
                createdAt = 1L,
            ),
        )
        assertTrue(store.articles.isEmpty())
        // 读取入口依据文章真实存在同步：旧残留标记不再提前显示已收藏
        assertFalse(store.getRecommendation(recId)!!.importedToLibrary)
        assertFalse(store.listRecommendations().single().importedToLibrary)
        val manager = RecommendManager(store = store, fetcher = fakeFetcher(), clock = { 81_000L })
        val result = manager.importToLibrary(recId, now = 81_001L)
        assertTrue(result.inserted)
        assertEquals(1, store.articles.size)
        assertEquals("https://arxiv.org/abs/2612.77777v1", result.article!!.url)
        assertTrue(store.getRecommendation(recId)!!.importedToLibrary)
    }

    @Test
    fun rc1StaleImportedFlagIsReconciledAtCardEntryPoints() = runBlocking {
        val store = FakeStore()
        store.seedDefaultSources()
        val sourceId = store.sources.first().id

        fun insertRec(externalId: String, url: String, imported: Boolean): Long {
            val id = store.insertRecommendation(
                Recommendation(
                    id = 0,
                    sourceId = sourceId,
                    externalId = externalId,
                    title = "Paper $externalId",
                    description = "",
                    url = url,
                    publishedAt = 100L,
                    matchTags = emptyList(),
                    aiSummary = null,
                    isRead = false,
                    isStarred = false,
                    importedToLibrary = imported,
                    createdAt = 1L,
                ),
            )
            assertTrue(id > 0)
            return id
        }

        fun addArticle(id: Long, url: String) {
            store.articles.add(
                Article(
                    id = id,
                    url = url,
                    title = "Article $id",
                    account = "旧来源",
                    publishTime = null,
                    coverPath = null,
                    summary = "",
                    tags = emptyList(),
                    folderId = 1L,
                    createdAt = 1L,
                ),
            )
        }

        // rc1 升级残留：标记已收藏=1，但收藏库没有同 URL 文章
        val staleUrl = "https://arxiv.org/abs/2612.88881v1"
        val staleId = insertRec("rc1-stale-1", staleUrl, imported = true)
        // 对照：标记=1 且文章存在 → 保持已收藏
        val keptUrl = "https://arxiv.org/abs/2612.88882v1"
        addArticle(501L, keptUrl)
        val keptId = insertRec("rc1-kept", keptUrl, imported = true)
        // 对照：标记=0 但同 URL 文章真实存在 → 同步为已收藏
        val existingUrl = "https://arxiv.org/abs/2612.88883v1"
        addArticle(502L, existingUrl)
        val existingId = insertRec("rc1-existing", existingUrl, imported = false)

        // 推荐卡列表入口：返回状态完全以同 URL 文章真实存在为准，并自愈残留行
        val listed = store.listRecommendations().associateBy { it.id }
        assertFalse(listed.getValue(staleId).importedToLibrary)
        assertTrue(listed.getValue(keptId).importedToLibrary)
        assertTrue(listed.getValue(existingId).importedToLibrary)
        assertFalse(store.recommendations.first { it.id == staleId }.importedToLibrary)
        assertTrue(store.recommendations.first { it.id == existingId }.importedToLibrary)

        // 单条读取入口同样自愈（绕过列表直接读取另一条残留标记）
        val stale2Url = "https://arxiv.org/abs/2612.88884v1"
        val stale2Id = insertRec("rc1-stale-2", stale2Url, imported = true)
        assertFalse(store.getRecommendation(stale2Id)!!.importedToLibrary)
        assertFalse(store.recommendations.first { it.id == stale2Id }.importedToLibrary)

        // 残留标记清理后可正常重新转入收藏（入口不会再提前显示已收藏并禁用按钮）
        val manager = RecommendManager(store = store, fetcher = fakeFetcher(), clock = { 82_000L })
        val result = manager.importToLibrary(staleId, now = 82_001L)
        assertTrue(result.inserted)
        assertEquals(1, store.articles.count { it.url == staleUrl })
        assertTrue(store.getRecommendation(staleId)!!.importedToLibrary)
        assertTrue(store.listRecommendations().first { it.id == staleId }.importedToLibrary)
    }

    @Test
    fun undoDeleteRestoresRecommendationImportedMarker() = runBlocking {
        val store = FakeStore()
        store.seedDefaultSources()
        val manager = RecommendManager(store = store, fetcher = fakeFetcher(), clock = { 83_000L })
        manager.refreshEnabled()
        val rec = store.recommendations.first { it.externalId.contains("2612.00001") }
        val imported = manager.importToLibrary(rec.id, now = 83_001L)
        assertTrue(imported.inserted)
        val article = imported.article!!
        assertTrue(store.getRecommendation(rec.id)!!.importedToLibrary)

        // 删除已导入文章 → 标记复位，推荐卡入口恢复可重导
        assertTrue(store.deleteArticleByUrl(rec.url))
        assertFalse(store.getRecommendation(rec.id)!!.importedToLibrary)
        assertFalse(store.listRecommendations().first { it.id == rec.id }.importedToLibrary)

        // 撤销删除恢复文章 → 推荐卡入口同步恢复已收藏标记
        store.restoreArticle(article)
        assertEquals(1, store.articles.size)
        assertTrue(store.getRecommendation(rec.id)!!.importedToLibrary)
        assertTrue(store.listRecommendations().first { it.id == rec.id }.importedToLibrary)
        val again = manager.importToLibrary(rec.id, now = 83_002L)
        assertFalse(again.inserted)
        assertTrue(again.alreadyInLibrary)
        assertEquals("已收藏过，无需重复转入", again.message)
        assertEquals(1, store.articles.size)
    }

    @Test
    fun clearBetweenStatsAndWeightCommitStopsBeforeNetwork() = runBlocking {
        val store = FakeStore()
        store.seedDefaultSources()
        store.tagStats = listOf(ArticleTagStat(listOf("过期关键词"), isRead = true, isStarred = true))
        store.afterStatsRead = { store.clearAllDataForTest() }
        val requests = mutableListOf<String>()
        val result = RecommendManager(store, fakeFetcher(requests)).refreshEnabled()
        assertTrue(result.cleared)
        assertTrue(requests.isEmpty())
        assertTrue(store.tagWeights.isEmpty())
        assertTrue(store.recommendations.isEmpty())
    }

    @Test
    fun clearDuringFetchSkipsTranslationAndFurtherWrites() = runBlocking {
        val store = FakeStore()
        store.addFeedSource("arXiv", "arxiv", "https://export.arxiv.org/api/query", 0L)
        val manager = RecommendManager(store, FeedFetcher { _, _ ->
            store.clearAllDataForTest()
            arxivFixture.toByteArray()
        }, translateTitles = { throw AssertionError("已清空的推荐不得再发起翻译") })
        assertTrue(manager.refreshEnabled().cleared)
        assertTrue(store.tagWeights.isEmpty())
        assertTrue(store.recommendations.isEmpty())
    }

    private suspend fun assertImportRejected(change: (FakeStore, Recommendation) -> Unit) {
        val store = FakeStore()
        val source = store.addFeedSource("期刊", "rss", "https://example.org/feed", 1L)
        val id = store.insertRecommendation(Recommendation(
            id = 0L, sourceId = source.id, externalId = "paper", title = "论文", description = "摘要",
            url = "https://example.org/paper", publishedAt = null, matchTags = emptyList(), aiSummary = null,
            isRead = false, isStarred = false, importedToLibrary = false, createdAt = 2L,
        ))
        store.afterRecommendationRead = { change(store, store.recommendations.single()) }
        val result = RecommendManager(store, fakeFetcher()).importToLibrary(id)
        assertEquals(MessageKind.ERROR, result.kind)
        assertNull(result.article)
        assertFalse(result.inserted)
        assertTrue(store.articles.isEmpty())
        assertTrue(store.recommendations.none { it.importedToLibrary })
    }

    @Test
    fun staleImportAfterClearRejectsEvenRecreatedIdAndUrl() = runBlocking {
        assertImportRejected { store, snapshot ->
            store.clearAllDataForTest()
            store.recommendations.add(snapshot)
        }
    }

    @Test
    fun staleImportRejectsRemovedSourceMissingRecordAndReplacedUrl() = runBlocking {
        assertImportRejected { store, snapshot -> assertTrue(store.deleteCustomFeedSource(snapshot.sourceId)) }
        assertImportRejected { store, _ -> store.sources.clear() }
        assertImportRejected { store, _ -> store.recommendations.clear() }
        assertImportRejected { store, snapshot ->
            store.recommendations[0] = snapshot.copy(url = "https://example.org/another")
        }
    }

    @Test
    fun refreshSkipsStaleResponseWhenSourceDeletedMidFlight() = runBlocking {
        val store = FakeStore()
        store.seedDefaultSources()
        val adder = RecommendManager(store = store, fetcher = fakeFetcher(), clock = { 90_000L })
        val addResult = adder.addCustomSource("自定义测试源", "https://example.com/feed.xml", now = 90_000L)
        assertTrue(addResult is AddFeedSourceResult.Success)
        val customId = (addResult as AddFeedSourceResult.Success).source.id
        store.sources.forEach { store.updateFeedSourceEnabled(it.id, it.id == customId) }
        val rss = """
            <?xml version="1.0"?>
            <rss version="2.0"><channel><title>Custom</title>
              <item><title>Custom feed item</title><link>https://example.com/post/1</link>
              <guid>g1</guid><description>custom</description></item>
            </channel></rss>
        """.trimIndent()
        val fetcher = FeedFetcher { url, _ ->
            // 受控交错①：网络请求返回前删除自定义源（并发删源）
            assertTrue(url.contains("example.com/feed.xml"))
            store.deleteCustomFeedSource(customId)
            rss.toByteArray(Charsets.UTF_8)
        }
        val manager = RecommendManager(store = store, fetcher = fetcher, clock = { 90_001L })
        val result = manager.refreshEnabled()
        assertEquals(0, result.added)
        assertEquals(0, store.recommendations.size)
        assertTrue(store.sources.none { it.id == customId })
        assertTrue(result.errors.isEmpty())
        assertEquals(MessageKind.SUCCESS, result.kind)
    }

    @Test
    fun refreshSkipsStaleResponseAfterDataClearedMidFlight() = runBlocking {
        val store = FakeStore()
        store.seedDefaultSources()
        store.tagStats = listOf(ArticleTagStat(listOf("锂硫电池"), isRead = true, isStarred = false))
        store.sources.forEach { store.updateFeedSourceEnabled(it.id, it.type == "arxiv") }
        val genBefore = store.recommendDataGeneration()
        val fetcher = FeedFetcher { url, _ ->
            if (url.contains("export.arxiv.org")) {
                // 受控交错②：网络请求返回前清空数据（递增推荐数据代次）
                store.clearAllDataForTest()
                arxivFixture.toByteArray(Charsets.UTF_8)
            } else {
                null
            }
        }
        val manager = RecommendManager(store = store, fetcher = fetcher, clock = { 91_000L })
        val result = manager.refreshEnabled()
        assertEquals(genBefore + 1, store.recommendDataGeneration())
        assertEquals(0, result.added)
        assertTrue(store.recommendations.isEmpty())
        assertEquals(0, store.recommendations.size)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun unmatchedItemsKeepMatchTagsEmpty() = runBlocking {
        val store = FakeStore()
        store.seedDefaultSources()
        store.sources.forEach { store.updateFeedSourceEnabled(it.id, it.type == "arxiv") }
        val photochemXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>arXiv Query</title>
              <entry>
                <id>http://arxiv.org/abs/2612.55555v1</id>
                <title>Photocatalytic C–H functionalization of quinones</title>
                <published>2026-12-08T00:00:00Z</published>
                <link href="https://arxiv.org/abs/2612.55555v1" rel="alternate"/>
                <summary>Visible-light-driven organic transformation with high quantum yield and selectivity under mild conditions.</summary>
              </entry>
            </feed>
        """.trimIndent()
        val urls = ArrayList<String>()
        val fetcher = FeedFetcher { url, _ ->
            urls.add(url)
            if (url.contains("export.arxiv.org")) photochemXml.toByteArray(Charsets.UTF_8) else null
        }
        val manager = RecommendManager(store = store, fetcher = fetcher, clock = { 92_000L })
        // 库内无标签 → 使用默认查询词 battery/electrochemistry/materials 拉回
        val result = manager.refreshEnabled()
        assertEquals(1, result.added)
        assertTrue(urls.first().contains("battery"))
        val rec = store.recommendations.single()
        assertTrue("标题/简介未命中任何关注词时 matchTags 必须为空", rec.matchTags.isEmpty())
        assertTrue(
            FeedParser.matchTags(rec.title + " " + rec.description, listOf("battery", "electrochemistry", "materials")).isEmpty(),
        )
    }

    @Test
    fun aiSummaryIsHonestWhenNotConfiguredAndGeneratedOnDemand() = runBlocking {
        val store = FakeStore()
        store.seedDefaultSources()
        val recId = store.insertRecommendation(
            Recommendation(
                id = 0,
                sourceId = store.sources.first().id,
                externalId = "ai-1",
                title = "Lithium sulfur battery",
                description = "A study of lithium sulfur battery chemistry.",
                url = "https://arxiv.org/abs/2612.00001v1",
                publishedAt = 123L,
                matchTags = listOf("锂硫电池"),
                aiSummary = null,
                isRead = false,
                isStarred = false,
                importedToLibrary = false,
                createdAt = 1L,
            ),
        )

        // 未配置 AI Key：诚实跳过，不伪造 AI 摘要
        val noKeyManager = RecommendManager(store = store, fetcher = fakeFetcher())
        val skipped = noKeyManager.generateAiSummary(recId)
        assertNull(skipped.summary)
        assertTrue(skipped.message.contains("未配置 AI Key"))
        assertEquals(MessageKind.WARNING, skipped.kind)
        assertNull(store.getRecommendation(recId)!!.aiSummary)

        // provider 明确返回 NotConfigured：同样诚实跳过
        val notConfiguredManager = RecommendManager(
            store = store,
            fetcher = fakeFetcher(),
            aiProvider = { RecommendAiResult.NotConfigured },
        )
        val nc = notConfiguredManager.generateAiSummary(recId)
        assertNull(nc.summary)
        assertTrue(nc.message.contains("未配置 AI Key"))
        assertNull(store.getRecommendation(recId)!!.aiSummary)

        // provider 失败：不写入伪造摘要
        val failingManager = RecommendManager(
            store = store,
            fetcher = fakeFetcher(),
            aiProvider = { RecommendAiResult.Failure("HTTP 401") },
        )
        val failed = failingManager.generateAiSummary(recId)
        assertNull(failed.summary)
        assertTrue(failed.message.contains("AI 摘要生成失败"))
        assertTrue(failed.message.contains("HTTP 401"))
        assertEquals(MessageKind.ERROR, failed.kind)
        assertNull(store.getRecommendation(recId)!!.aiSummary)

        // 配置 AI 且成功：写入中文简介；已有摘要不重复请求
        var calls = 0
        val okManager = RecommendManager(
            store = store,
            fetcher = fakeFetcher(),
            aiProvider = {
                calls++
                RecommendAiResult.Success("该研究探讨锂硫电池反应机理与容量衰减。")
            },
        )
        val ok = okManager.generateAiSummary(recId)
        assertEquals("该研究探讨锂硫电池反应机理与容量衰减。", ok.summary)
        assertEquals("已生成 AI 摘要", ok.message)
        assertEquals(MessageKind.SUCCESS, ok.kind)
        assertEquals(1, calls)
        assertEquals("该研究探讨锂硫电池反应机理与容量衰减。", store.getRecommendation(recId)!!.aiSummary)
        val cached = okManager.generateAiSummary(recId)
        assertEquals("已有 AI 摘要", cached.message)
        assertEquals(1, calls)
    }

    // ------------------------------------------------------------------
    // v3.1.3：本地 brief、源状态落库、重试退避、AI 批量要点与并发守卫
    // ------------------------------------------------------------------
    private val longEnAbstract =
        "Lithium sulfur batteries suffer from polysulfide shuttling. However, the underlying mechanism remains unclear. " +
            "Herein, we develop a single-atom catalyst to address polysulfide shuttling in lithium sulfur cathodes. " +
            "The cell delivers 1280 mAh g-1 at 0.5 C and retains 91.5% capacity after 500 cycles."
    private val longZhAbstract =
        "本研究针对锂硫电池中多硫化物穿梭导致容量衰减的问题，采用单原子催化剂调控正极反应动力学。结果表明，该催化剂能够显著抑制多硫化物穿梭，并在多次循环后保持较高容量。"
    private val longEnRss = """
        <rss><channel><item>
          <title>Catalyst paper for lithium sulfur batteries</title>
          <link>https://example.org/p1</link><guid>ok-1</guid>
          <description>$longEnAbstract</description>
        </item></channel></rss>
    """.trimIndent()

    private fun seedLongRecs(store: FakeStore, count: Int, zh: Boolean = false): List<Long> {
        val src = store.addFeedSource("RSS", "rss", "https://example.org/feed", 0)
        val ids = ArrayList<Long>()
        for (i in 0 until count) {
            val rec = Recommendation(
                id = 0, sourceId = src.id, externalId = "long-$i",
                title = if (zh) "锂硫电池研究进展 $i" else "Single-atom catalyst for lithium sulfur batteries $i",
                description = if (zh) longZhAbstract else "$longEnAbstract Sample $i",
                url = "https://example.org/long/$i",
                publishedAt = 1_000L + i, matchTags = listOf("锂硫电池"),
                aiSummary = null, isRead = false, isStarred = false, importedToLibrary = false,
                createdAt = 1_000L + i, sourceName = src.name, sourceType = "rss",
                lang = if (zh) "zh" else "en",
            )
            val enriched = RecommendZh.enrich(rec)
            assertEquals(
                if (zh) RecommendBriefKind.NATIVE else RecommendBriefKind.EXTRACT,
                enriched.briefKind,
            )
            ids.add(store.insertRecommendation(enriched))
        }
        return ids
    }

    private fun validBatchResponse(user: String): String {
        val ids = Regex("\"id\":(\\d+)").findAll(user).map { it.groupValues[1].toInt() }.toList()
        val suffixes = listOf("结果表现优异。", "结果具有前景。", "结果保持稳定。", "结果令人满意。")
        return ids.joinToString(prefix = "[", postfix = "]") { id ->
            val content = "该研究针对锂硫电池中多硫化物穿梭导致容量衰减的问题，采用单原子催化剂调控正极反应动力学，" +
                "并在0.5 C倍率下实现1280 mAh g-1容量与500次循环后91.5%的容量保持率。${suffixes[id % suffixes.size]}"
            """{"id":$id,"titleZh":"锂硫电池单原子催化剂研究","content":"$content","purpose":"旨在抑制多硫化物穿梭并提升锂硫电池循环稳定性。"}"""
        }
    }

    @Test
    fun refreshWritesLocalBriefAndEncodedFailureStatus() = runBlocking {
        val store = FakeStore()
        val ok = store.addFeedSource("长摘要 RSS", "rss", "https://example.org/ok", 0)
        val bad = store.addFeedSource("坏源", "rss", "https://example.org/bad", 0)
        var now = 1_000_000L
        val manager = RecommendManager(
            store = store,
            fetcher = FeedFetcher { url, _ ->
                if (url.contains("/ok")) longEnRss.toByteArray() else null
            },
            clock = { now },
            retryDelay = {},
        )
        val result = manager.refreshEnabled()
        assertEquals(1, result.added)
        assertEquals(1, result.succeededSources)
        assertEquals(1, result.failedSources)
        val rec = store.recommendations.single()
        assertEquals(RecommendBriefKind.EXTRACT, rec.briefKind)
        assertEquals(RecommendBrief.VERSION, rec.briefVersion)
        assertTrue(rec.briefContent!!.contains("single-atom catalyst"))
        assertTrue(rec.briefPurpose!!.contains("remains unclear"))
        assertNotNull(rec.dedupeKey)
        val okSource = store.sources.first { it.id == ok.id }
        assertEquals(now, okSource.lastFetchedAt)
        assertEquals(now, okSource.lastAttemptAt)
        assertNull(okSource.lastError)
        assertEquals(SourceHealth.OK, RecommendRefreshPolicy.healthOf(okSource, now))
        val badSource = store.sources.first { it.id == bad.id }
        assertEquals(now, badSource.lastAttemptAt)
        assertNull(badSource.lastFetchedAt)
        assertTrue(badSource.lastError!!.startsWith("offline|"))
        assertNotNull(RecommendRefreshPolicy.errorTextOf(badSource))
        assertEquals(SourceHealth.ERROR, RecommendRefreshPolicy.healthOf(badSource, now))
    }

    @Test
    fun failureKeepsLastFetchedAtAndLaterSuccessClearsError() = runBlocking {
        val store = FakeStore()
        val source = store.addFeedSource("RSS", "rss", "https://example.org/feed", 0)
        store.sources[0] = source.copy(lastFetchedAt = 500L, lastAttemptAt = 500L, lastError = null)
        var succeed = false
        var now = 10_000L
        val manager = RecommendManager(
            store = store,
            fetcher = FeedFetcher { _, _ -> if (succeed) longEnRss.toByteArray() else null },
            clock = { now },
            retryDelay = {},
        )
        manager.refreshEnabled()
        val afterFail = store.sources.single()
        assertEquals(500L, afterFail.lastFetchedAt)
        assertEquals(10_000L, afterFail.lastAttemptAt)
        assertTrue(afterFail.lastError!!.startsWith("offline|"))

        now = 20_000L
        succeed = true
        manager.refreshEnabled()
        val afterOk = store.sources.single()
        assertNull(afterOk.lastError)
        assertEquals(20_000L, afterOk.lastFetchedAt)
        assertEquals(20_000L, afterOk.lastAttemptAt)
    }

    @Test
    fun transientErrorsRetryTwiceWithBackoffWhileHardErrorsDoNotRetry() = runBlocking {
        val store = FakeStore()
        store.addFeedSource("超时源", "rss", "https://example.org/timeout", 0)
        store.addFeedSource("404源", "rss", "https://example.org/hard", 0)
        store.addFeedSource("429源", "rss", "https://example.org/limit", 0)
        val calls = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
        val delays = ArrayList<Long>()
        // 自定义 fetcher 覆盖细粒度错误分类（timeout / http_4xx / http_429）
        val detailed = object : FeedFetcher {
            override fun fetch(url: String, accept: String?): ByteArray? = null
            override fun fetchDetailed(url: String, accept: String?): FetchResult {
                val key = when {
                    url.contains("timeout") -> "timeout"
                    url.contains("hard") -> "hard"
                    else -> "limit"
                }
                val n = calls.getOrPut(key) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet()
                return when (key) {
                    "timeout" -> if (n <= 2) FetchResult.Err("timeout", null, "请求超时（>25 秒）") else FetchResult.Ok(longEnRss.toByteArray(), 200)
                    "hard" -> FetchResult.Err("http_4xx", 404, "源地址无效或被拒绝（HTTP 404）")
                    else -> if (n == 1) FetchResult.Err("http_429", 429, "被限流（429），稍后自动重试", retryAfterSeconds = 5)
                    else FetchResult.Err("http_429", 429, "被限流（429），稍后自动重试", retryAfterSeconds = 30)
                }
            }
        }
        val retryManager = RecommendManager(
            store = store,
            fetcher = detailed,
            clock = { 50_000L },
            retryDelay = { delays.add(it) },
        )
        val result = retryManager.refreshEnabled()
        assertEquals(3, result.perSource.size)
        assertEquals(3, calls.getValue("timeout").get())
        assertEquals(1, calls.getValue("hard").get())
        assertEquals(2, calls.getValue("limit").get())
        // 超时源两次重试（≈2s、≈6s）；429 首次遵守 Retry-After=5s，第二次 Retry-After=30s>20s 放弃
        assertEquals(1, delays.count { it in 2000L..2400L })
        assertEquals(1, delays.count { it in 6000L..6400L })
        assertEquals(1, delays.count { it == 5000L })
        // 仅超时源最终成功入库
        assertEquals(1, result.added)
        assertEquals(1, result.succeededSources)
        assertEquals(2, result.failedSources)
        val hard = store.sources.first { it.url.contains("hard") }
        assertTrue(hard.lastError!!.startsWith("http_4xx|"))
        val limit = store.sources.first { it.url.contains("limit") }
        assertTrue(limit.lastError!!.startsWith("http_429|"))
    }

    @Test
    fun cancellationDoesNotRecordFailure() = runBlocking {
        val store = FakeStore()
        store.addFeedSource("RSS", "rss", "https://example.org/feed", 0)
        val manager = RecommendManager(
            store = store,
            fetcher = FeedFetcher { _, _ -> throw kotlinx.coroutines.CancellationException("cancelled") },
            retryDelay = {},
        )
        val caught = try {
            manager.refreshEnabled()
            false
        } catch (_: kotlinx.coroutines.CancellationException) {
            true
        }
        assertTrue(caught)
        val source = store.sources.single()
        assertNull(source.lastAttemptAt)
        assertNull(source.lastError)
    }

    @Test
    fun generatePendingBriefsNoKeyMakesZeroCallsAndNoAbstractNeverCalls() = runBlocking {
        val store = FakeStore()
        seedLongRecs(store, 2)
        var calls = 0
        val noKey = RecommendManager(
            store = store,
            fetcher = fakeFetcher(),
            briefProvider = { _, _, _ -> calls++; "[]" },
            briefReady = { false },
        )
        val res = noKey.generatePendingBriefs()
        assertEquals(0, res.attempted)
        assertEquals(0, calls)
        assertEquals("not_configured", res.skippedReason)
        assertTrue(store.recommendations.all { it.briefKind == RecommendBriefKind.EXTRACT })

        // 无摘要条目手动生成也不调用 AI
        val src = store.sources.first()
        val shortId = store.insertRecommendation(
            RecommendZh.enrich(
                Recommendation(
                    id = 0, sourceId = src.id, externalId = "short-1", title = "量子位短讯",
                    description = "短摘要", url = "https://example.org/short", publishedAt = 999L,
                    matchTags = emptyList(), aiSummary = null, isRead = false, isStarred = false,
                    importedToLibrary = false, createdAt = 999L, sourceName = src.name, sourceType = "rss",
                    lang = "zh",
                ),
            ),
        )
        assertEquals(RecommendBriefKind.NO_ABSTRACT, store.getRecommendation(shortId)!!.briefKind)
        val readyManager = RecommendManager(
            store = store, fetcher = fakeFetcher(),
            briefProvider = { _, _, _ -> calls++; "[]" },
            briefReady = { true },
        )
        val outcome = readyManager.generateBrief(shortId)
        assertEquals(0, calls)
        assertTrue(outcome.message.contains("来源未提供摘要"))
        assertEquals(MessageKind.WARNING, outcome.kind)
    }

    @Test
    fun generatePendingBriefsProcessesTop8InBatchesOf4AndWritesAiBrief() = runBlocking {
        val store = FakeStore()
        seedLongRecs(store, 10)
        val batchSizes = ArrayList<Int>()
        var calls = 0
        val manager = RecommendManager(
            store = store,
            fetcher = fakeFetcher(),
            briefProvider = { _, user, timeout ->
                calls++
                assertEquals(30L, timeout)
                batchSizes.add(Regex("\"id\":").findAll(user).count())
                validBatchResponse(user)
            },
            briefModel = { "mock-model" },
            clock = { 42_000L },
        )
        val res = manager.generatePendingBriefs()
        assertEquals(2, calls)
        assertEquals(listOf(4, 4), batchSizes)
        assertEquals(8, res.succeeded)
        assertEquals(0, res.failed)
        assertEquals(8, res.attempted)
        val aiRows = store.recommendations.filter { it.briefKind == RecommendBriefKind.AI }
        assertEquals(8, aiRows.size)
        assertEquals(2, store.recommendations.count { it.briefKind == RecommendBriefKind.EXTRACT })
        assertTrue(aiRows.all { it.briefModel == "mock-model" && it.briefAt == 42_000L })
        assertTrue(aiRows.all { it.briefVersion == RecommendBrief.VERSION && it.briefAttempts == 0 })
        assertTrue(aiRows.all { it.titleZh == "锂硫电池单原子催化剂研究" && it.zhKind == RecommendZhKind.AI })
        assertTrue(aiRows.all { it.briefPurpose == "旨在抑制多硫化物穿梭并提升锂硫电池循环稳定性。" })
        assertTrue(aiRows.all { it.briefContent!!.startsWith("该研究针对锂硫电池") })
        // 第二次调用处理剩余 2 条
        val second = manager.generatePendingBriefs()
        assertEquals(2, second.succeeded)
        assertEquals(3, calls)
        assertEquals(10, store.recommendations.count { it.briefKind == RecommendBriefKind.AI })
    }

    @Test
    fun generatePendingBriefsInvalidResponseIncrementsAttemptsAndStopsAtTwo() = runBlocking {
        val store = FakeStore()
        val ids = seedLongRecs(store, 1)
        var calls = 0
        val manager = RecommendManager(
            store = store,
            fetcher = fakeFetcher(),
            briefProvider = { _, _, _ ->
                calls++
                """[{"id":0,"titleZh":"锂硫电池","content":"太短","purpose":""}]"""
            },
        )
        val first = manager.generatePendingBriefs()
        assertEquals(1, calls)
        assertEquals(1, first.failed)
        assertEquals(0, first.succeeded)
        val rec1 = store.getRecommendation(ids.single())!!
        assertEquals(RecommendBriefKind.EXTRACT, rec1.briefKind)
        assertEquals(1, rec1.briefAttempts)
        assertTrue(rec1.briefContent!!.contains("single-atom catalyst"))

        val second = manager.generatePendingBriefs()
        assertEquals(2, calls)
        assertEquals(1, second.failed)
        assertEquals(1, second.attempted)
        assertEquals(2, store.getRecommendation(ids.single())!!.briefAttempts)

        // attempts 已达上限 2：不再自动请求
        val third = manager.generatePendingBriefs()
        assertEquals(2, calls)
        assertEquals(0, third.attempted)
        assertEquals("empty", third.skippedReason)
        assertEquals(RecommendBriefKind.EXTRACT, store.getRecommendation(ids.single())!!.briefKind)
    }

    @Test
    fun generatePendingBriefsAbortsOnFatalAuthErrorAndReportsOnce() = runBlocking {
        val store = FakeStore()
        val ids = seedLongRecs(store, 8)
        var calls = 0
        val manager = RecommendManager(
            store = store,
            fetcher = fakeFetcher(),
            briefProvider = { _, _, _ ->
                calls++
                throw BriefAiCallException("API Key 无效或无权限（HTTP 401）", fatal = true)
            },
        )
        val res = manager.generatePendingBriefs()
        assertEquals(1, calls)
        assertTrue(res.aborted)
        assertEquals(4, res.attempted)
        assertEquals(4, res.failed)
        assertTrue(res.message!!.contains("HTTP 401"))
        assertTrue(store.recommendations.all { it.briefKind == RecommendBriefKind.EXTRACT })
        // 首批评测的 4 条 attempts=1，其余 4 条尚未请求保持 0
        val attempts = store.recommendations.map { it.briefAttempts }.sorted()
        assertEquals(listOf(0, 0, 0, 0, 1, 1, 1, 1), attempts)
    }

    @Test
    fun manualBriefMakesSingleRequestOnDoubleClickAndAllowsRegenerate() = runBlocking {
        val store = FakeStore()
        val id = seedLongRecs(store, 1).single()
        var calls = 0
        val manager = RecommendManager(
            store = store,
            fetcher = fakeFetcher(),
            briefProvider = { _, user, _ ->
                calls++
                Thread.sleep(250)
                validBatchResponse(user)
            },
            briefModel = { "mock-model" },
            clock = { 99_000L },
        )
        val firstJob = async { manager.generateBrief(id) }
        kotlinx.coroutines.delay(60)
        val secondJob = async { manager.generateBrief(id) }
        val first = firstJob.await()
        val second = secondJob.await()
        assertEquals(1, calls)
        assertEquals(1, listOf(first, second).count { it.kind == MessageKind.SUCCESS })
        assertEquals(1, listOf(first, second).count { it.kind == MessageKind.INFO })

        val saved = store.getRecommendation(id)!!
        assertEquals(RecommendBriefKind.AI, saved.briefKind)
        assertEquals("mock-model", saved.briefModel)
        assertEquals(RecommendZhKind.AI, saved.zhKind)
        assertEquals("锂硫电池单原子催化剂研究", saved.titleZh)
        // 重新生成（force=true）仍可再次请求并覆盖
        val again = manager.generateBrief(id)
        assertEquals(2, calls)
        assertEquals(MessageKind.SUCCESS, again.kind)
    }

    @Test
    fun generatePendingBriefsDiscardsStaleGenerationAfterClear() = runBlocking {
        val store = FakeStore()
        seedLongRecs(store, 2)
        var calls = 0
        val manager = RecommendManager(
            store = store,
            fetcher = fakeFetcher(),
            briefProvider = { _, user, _ ->
                calls++
                store.clearAllDataForTest()
                validBatchResponse(user)
            },
        )
        val res = manager.generatePendingBriefs()
        assertEquals(1, calls)
        assertTrue(res.succeeded == 0)
        assertTrue(store.recommendations.isEmpty())
    }

    @Test
    fun importSummaryUsesAiOrNativeBriefContent() = runBlocking {
        val store = FakeStore()
        val src = store.addFeedSource("RSS", "rss", "https://example.org/feed", 0)
        val native = RecommendZh.enrich(
            Recommendation(
                id = 0, sourceId = src.id, externalId = "native-1", title = "锂硫电池新进展",
                description = longZhAbstract, url = "https://example.org/native", publishedAt = 10L,
                matchTags = listOf("锂硫电池"), aiSummary = null, isRead = false, isStarred = false,
                importedToLibrary = false, createdAt = 10L, sourceName = src.name, sourceType = "rss", lang = "zh",
            ),
        )
        val nativeId = store.insertRecommendation(native)
        val manager = RecommendManager(store, fakeFetcher())
        val nativeRes = manager.importToLibrary(nativeId)
        assertTrue(nativeRes.inserted)
        assertEquals(native.briefContent, nativeRes.article!!.summary)

        val aiRec = Recommendation(
            id = 0, sourceId = src.id, externalId = "ai-1", title = "Paper AI", description = longEnAbstract,
            url = "https://example.org/ai", publishedAt = 20L, matchTags = emptyList(), aiSummary = null,
            isRead = false, isStarred = false, importedToLibrary = false, createdAt = 20L,
            sourceName = src.name, sourceType = "rss", lang = "en",
            briefContent = "AI 主要内容", briefPurpose = "AI 研究目的", briefKind = RecommendBriefKind.AI,
            briefVersion = 1,
        )
        val aiId = store.insertRecommendation(aiRec)
        val aiRes = manager.importToLibrary(aiId)
        assertTrue(aiRes.inserted)
        assertEquals("AI 主要内容\n目的：AI 研究目的", aiRes.article!!.summary)

        val extract = RecommendZh.enrich(
            Recommendation(
                id = 0, sourceId = src.id, externalId = "extract-1", title = "Extract paper",
                description = longEnAbstract, url = "https://example.org/extract", publishedAt = 30L,
                matchTags = emptyList(), aiSummary = null, isRead = false, isStarred = false,
                importedToLibrary = false, createdAt = 30L, sourceName = src.name, sourceType = "rss", lang = "en",
            ),
        )
        val extractId = store.insertRecommendation(extract)
        val extractRes = manager.importToLibrary(extractId)
        assertTrue(extractRes.inserted)
        assertEquals(longEnAbstract, extractRes.article!!.summary)
    }

    @Test
    fun dedupeKeySkipsCrossSourceDuplicateRows() = runBlocking {
        val store = FakeStore()
        val src = store.addFeedSource("RSS", "rss", "https://example.org/feed", 0)
        val first = Recommendation(
            id = 0, sourceId = src.id, externalId = "a-1", title = "Paper A", description = "d",
            url = "https://example.org/a", publishedAt = 1L, matchTags = emptyList(), aiSummary = null,
            isRead = false, isStarred = false, importedToLibrary = false, createdAt = 1L,
            sourceName = src.name, sourceType = "rss", dedupeKey = "doi:10.1/dup",
        )
        val second = first.copy(externalId = "a-2", title = "Paper A duplicate", dedupeKey = "doi:10.1/dup")
        val write = store.writeRecommendationsForSource(store.dataGeneration, src.id, 100L, listOf(first, second))
        assertEquals(1, write.added)
        assertEquals(1, store.recommendations.size)
    }

    // ------------------------------------------------------------------
    // GPT 终验 P1：短摘要统一 <80 禁调 AI / 数字 id / 配置变更失效 / attempts 保护
    // ------------------------------------------------------------------
    private fun seedZhRec(store: FakeStore, len: Int, title: String, externalId: String, url: String): Long {
        val src = store.addFeedSource("RSS", "rss", "https://example.org/feed", 0)
        val unit = "锂硫电池单原子催化剂抑制多硫化物穿梭并提升循环稳定性与容量保持率"
        val sb = StringBuilder()
        while (sb.length < len) sb.append(unit)
        val desc = sb.toString().take(len)
        val rec = RecommendZh.enrich(
            Recommendation(
                id = 0, sourceId = src.id, externalId = externalId, title = title, description = desc,
                url = url, publishedAt = 10L, matchTags = listOf("锂硫电池"), aiSummary = null,
                isRead = false, isStarred = false, importedToLibrary = false, createdAt = 10L,
                sourceName = src.name, sourceType = "rss", lang = "zh",
            ),
        )
        return store.insertRecommendation(rec)
    }

    @Test
    fun chineseShortAbstract79NeverCallsAiOnAutoOrManualBut80Does() = runBlocking {
        val store = FakeStore()
        val id79 = seedZhRec(store, 79, "锂硫电池研究七十九", "zh-79", "https://example.org/79")
        val id80 = seedZhRec(store, 80, "锂硫电池研究八十", "zh-80", "https://example.org/80")
        val calls = ArrayList<String>()
        val provider: (String, String, Long) -> String? = { _, user, _ ->
            calls.add(user)
            "[]"
        }
        val manager = RecommendManager(
            store = store, fetcher = fakeFetcher(), briefProvider = provider,
            briefReady = { true }, briefModel = { "m" }, clock = { 100L },
        )
        // 手动：79 字 0 请求；80 字 1 请求
        val out79 = manager.generateBrief(id79)
        assertEquals(0, calls.size)
        assertTrue(out79.message.contains("摘要过短"))
        assertEquals(MessageKind.WARNING, out79.kind)
        manager.generateBrief(id80)
        assertEquals(1, calls.size)
        assertEquals(1, Regex("\\\"id\\\":").findAll(calls[0]).count())
        assertTrue(calls[0].contains("锂硫电池研究八十"))
        // 自动：79 不进入 pending/请求，仅 80 进入
        calls.clear()
        val res = manager.generatePendingBriefs()
        assertEquals(1, calls.size)
        assertEquals(1, res.attempted)
        assertTrue(calls[0].contains("锂硫电池研究八十"))
        assertFalse(calls[0].contains("锂硫电池研究七十九"))
        assertEquals(0, store.getRecommendation(id79)!!.briefAttempts)
        assertEquals(RecommendBriefKind.NATIVE, store.getRecommendation(id79)!!.briefKind)
        assertEquals(RecommendBriefKind.NATIVE, store.getRecommendation(id80)!!.briefKind)
    }

    @Test
    fun resetAttemptsRequiresGenerationAndExternalId() {
        val store = FakeStore()
        val id = seedLongRecs(store, 1).single()
        store.recommendations[0] = store.recommendations[0].copy(briefAttempts = 2)
        assertFalse(store.resetRecommendationBriefAttempts(store.dataGeneration + 1, id, "long-0"))
        assertEquals(2, store.getRecommendation(id)!!.briefAttempts)
        assertFalse(store.resetRecommendationBriefAttempts(store.dataGeneration, id, "wrong-external"))
        assertEquals(2, store.getRecommendation(id)!!.briefAttempts)
        assertTrue(store.resetRecommendationBriefAttempts(store.dataGeneration, id, "long-0"))
        assertEquals(0, store.getRecommendation(id)!!.briefAttempts)
    }

    @Test
    fun pendingBriefsDiscardsResultWhenModelChangesMidFlight() = runBlocking {
        val store = FakeStore()
        val id = seedLongRecs(store, 1).single()
        var model = "model-A"
        var version = "cfg-A"
        var calls = 0
        val manager = RecommendManager(
            store = store, fetcher = fakeFetcher(),
            briefProvider = { _, user, _ ->
                calls++
                model = "model-B"
                version = "cfg-B"
                validBatchResponse(user)
            },
            briefReady = { true }, briefModel = { model }, briefConfigVersion = { version },
            clock = { 5_000L },
        )
        val res = manager.generatePendingBriefs()
        assertEquals(1, calls)
        assertEquals(0, res.succeeded)
        assertEquals("config_changed", res.skippedReason)
        assertTrue(res.aborted)
        assertTrue(res.message!!.contains("配置已变更"))
        val saved = store.getRecommendation(id)!!
        assertEquals(RecommendBriefKind.EXTRACT, saved.briefKind)
        assertNull(saved.briefModel)
        assertTrue(saved.briefContent!!.contains("single-atom catalyst"))
    }

    @Test
    fun pendingBriefsDiscardsResultWhenKeyRemovedMidFlight() = runBlocking {
        val store = FakeStore()
        val id = seedLongRecs(store, 1).single()
        var ready = true
        val manager = RecommendManager(
            store = store, fetcher = fakeFetcher(),
            briefProvider = { _, user, _ ->
                ready = false
                validBatchResponse(user)
            },
            briefReady = { ready }, briefModel = { "model-A" },
            briefConfigVersion = { if (ready) "cfg-A" else "none" },
            clock = { 5_000L },
        )
        val res = manager.generatePendingBriefs()
        assertEquals("config_changed", res.skippedReason)
        assertEquals(0, res.succeeded)
        assertEquals(RecommendBriefKind.EXTRACT, store.getRecommendation(id)!!.briefKind)
        assertNull(store.getRecommendation(id)!!.briefModel)
    }

    @Test
    fun pendingBriefsStopsRemainingBatchesAfterConfigChange() = runBlocking {
        val store = FakeStore()
        val ids = seedLongRecs(store, 8)
        var model = "model-A"
        var version = "cfg-A"
        var calls = 0
        val manager = RecommendManager(
            store = store, fetcher = fakeFetcher(),
            briefProvider = { _, user, _ ->
                calls++
                if (calls == 1) {
                    model = "model-B"
                    version = "cfg-B"
                }
                validBatchResponse(user)
            },
            briefReady = { true }, briefModel = { model }, briefConfigVersion = { version },
        )
        val res = manager.generatePendingBriefs()
        assertEquals(1, calls) // 第二批不得再发请求
        assertEquals("config_changed", res.skippedReason)
        assertEquals(0, res.succeeded)
        assertTrue(store.recommendations.filter { it.id in ids }.all { it.briefKind == RecommendBriefKind.EXTRACT })
    }

    @Test
    fun manualBriefDiscardsWhenConfigChangesAndNormalReturnWritesCapturedModel() = runBlocking {
        val store = FakeStore()
        val id = seedLongRecs(store, 1).single()
        var model = "model-A"
        var version = "cfg-A"
        var mutate = true
        var calls = 0
        val manager = RecommendManager(
            store = store, fetcher = fakeFetcher(),
            briefProvider = { _, user, _ ->
                calls++
                if (mutate) {
                    model = "model-B"
                    version = "cfg-B"
                }
                validBatchResponse(user)
            },
            briefReady = { true }, briefModel = { model }, briefConfigVersion = { version },
            clock = { 9_000L },
        )
        val changed = manager.generateBrief(id)
        assertEquals(1, calls)
        assertEquals(MessageKind.WARNING, changed.kind)
        assertTrue(changed.message.contains("配置已变更"))
        val untouched = store.getRecommendation(id)!!
        assertEquals(RecommendBriefKind.EXTRACT, untouched.briefKind)
        assertNull(untouched.briefModel)
        assertNull(untouched.briefAt)

        // 正常返回路径：写请求开始时的模型 A
        mutate = false
        model = "model-A"
        version = "cfg-A2"
        val ok = manager.generateBrief(id)
        assertEquals(2, calls)
        assertEquals(MessageKind.SUCCESS, ok.kind)
        val saved = store.getRecommendation(id)!!
        assertEquals(RecommendBriefKind.AI, saved.briefKind)
        assertEquals("model-A", saved.briefModel)
        assertEquals(9_000L, saved.briefAt)
    }
}
