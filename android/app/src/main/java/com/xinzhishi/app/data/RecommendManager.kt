package com.xinzhishi.app.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 推荐系统存储抽象：ArticleRepository 提供 SQLite 实现；
 * JVM 单元测试可用内存实现直接验证去重、标签权重、转收藏幂等性、源状态落库与 brief 生成。
 */
interface RecommendStore {
    fun listFeedSources(): List<FeedSource>
    fun addFeedSource(name: String, type: String, url: String, nowMs: Long): FeedSource
    fun updateFeedSourceEnabled(id: Long, enabled: Boolean): Boolean
    fun updateFeedSourceLastFetched(id: Long, fetchedAt: Long): Boolean
    fun deleteCustomFeedSource(id: Long): Boolean
    fun recommendationExists(externalId: String): Boolean
    fun getRecommendation(id: Long): Recommendation?
    fun listRecommendations(sourceType: String? = null): List<Recommendation>
    fun insertRecommendation(rec: Recommendation): Long
    fun setRecommendationRead(id: Long, read: Boolean): Boolean
    fun setRecommendationStarred(id: Long, starred: Boolean): Boolean
    fun setRecommendationAiSummary(id: Long, summary: String): Boolean
    fun listArticleTagStats(): List<ArticleTagStat>
    fun replaceTagWeightsIfCurrent(expectedGeneration: Long, weights: List<TagWeight>): Boolean
    fun listTagWeights(): List<TagWeight>
    /** 进程内推荐数据代次：清空数据时递增，用于阻止清空前发起的旧刷新响应写回 */
    fun recommendDataGeneration(): Long
    /**
     * 在仓库锁内原子校验代次与目标源（仍存在且启用）后批量写入推荐并更新 last_fetched_at；
     * 旧代次 / 源已删 / 源已停用返回 skipped=true（静默跳过，不写库、不抛异常）。
     */
    fun writeRecommendationsForSource(
        expectedGeneration: Long,
        sourceId: Long,
        nowMs: Long,
        items: List<Recommendation>,
    ): RecommendWriteOutcome

    /**
     * 记录一次源尝试（DB v8 feed_sources.last_attempt_at / last_error）：
     * - errorEncoded == null：成功（last_attempt_at=last_fetched_at=attemptAt, last_error=NULL）；
     * - errorEncoded != null：失败（last_attempt_at=attemptAt, last_error=…，不动 last_fetched_at）。
     * 在仓库锁内校验代次与源仍存在；否则静默返回 false。
     */
    fun recordSourceAttempt(
        expectedGeneration: Long,
        sourceId: Long,
        attemptAt: Long,
        errorEncoded: String?,
    ): Boolean

    /** 待生成 AI 中文要点的条目（extract/native、attempts < 2、非 ai），按时间倒序取前 limit 条 */
    fun listPendingBriefs(limit: Int = 200): List<Recommendation>

    /** 代次三条件原子写入 AI 中文要点（id + external_id + 代次），返回是否写入成功 */
    fun updateRecommendationBriefIfCurrent(
        expectedGeneration: Long,
        id: Long,
        externalId: String,
        content: String,
        purpose: String?,
        titleZh: String?,
        model: String?,
        atMs: Long,
    ): Boolean

    /** 失败时 brief_attempts+1（仅当行仍存在、代次一致且 brief_kind <> 'ai'） */
    fun markBriefAttemptIfCurrent(expectedGeneration: Long, id: Long, externalId: String): Boolean

    /** 手动触发时重置 attempts（代次与 externalId 双重保护，旧响应/已删除行不得重置） */
    fun resetRecommendationBriefAttempts(expectedGeneration: Long, id: Long, externalId: String): Boolean

    /** 每源最近条目日期（SELECT source_id, MAX(COALESCE(published_at, created_at)) ...），无需加列 */
    fun latestItemAtBySource(): Map<Long, Long>

    fun importRecommendationToLibrary(
        expectedGeneration: Long,
        rec: Recommendation,
        sourceLabel: String,
        nowMs: Long,
    ): RecommendationImportOutcome
}

/** 推荐源抓取抽象（真实实现 [SafeFeedFetcher] 全程复用 SafeHttpClient） */
fun interface FeedFetcher {
    /** 旧签名：返回响应字节；网络失败、超限或安全策略拒绝时返回 null（不抛异常） */
    fun fetch(url: String, accept: String?): ByteArray?

    /**
     * 细粒度抓取：默认把旧签名结果适配为 Ok / offline；真实实现覆盖为 getBytesDetailed。
     * 保持 fun interface 单抽象方法，既有测试 lambda 零改动。
     */
    fun fetchDetailed(url: String, accept: String?): FetchResult =
        fetch(url, accept)?.let { FetchResult.Ok(it, 200) }
            ?: FetchResult.Err("offline", null, "网络不可用或请求被拒绝")
}

/**
 * 公开科研源安全抓取：
 * - 复用调用方传入的基础 OkHttpClient 派生短超时客户端（connect 8s / read 15s / write 6s / call 25s）；
 * - 按 host 串行 hostGate（arXiv 同 host 间隔 ≥3s），Semaphore(3) 并发由 RecommendManager 控制；
 * - 实际请求经 SafeHttpClient.getBytesDetailed：自定义安全 Dns + 手动逐跳重定向 ≤3 跳 + 2MB 流式上限
 *   + 细粒度错误分类（offline/dns/timeout/tls/http_4xx/http_5xx/http_429/too_large/not_feed/policy）。
 */
class SafeFeedFetcher(
    baseClient: OkHttpClient,
    private val isOnline: () -> Boolean = { true },
) : FeedFetcher {
    private val client: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
        .writeTimeout(WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
        .callTimeout(CALL_TIMEOUT_SEC, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    override fun fetch(url: String, accept: String?): ByteArray? =
        (fetchDetailed(url, accept) as? FetchResult.Ok)?.bytes

    override fun fetchDetailed(url: String, accept: String?): FetchResult {
        val host = hostOf(url)
        val lock = hostLocks.computeIfAbsent(host) { ReentrantLock() }
        lock.withLock {
            if (host.contains("arxiv.org")) {
                val now = System.currentTimeMillis()
                val last = hostLastAt[host] ?: 0L
                val waitMs = RecommendRefreshPolicy.arxivHostWaitMs(host, last, now)
                if (waitMs > 0) {
                    try {
                        Thread.sleep(waitMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
                hostLastAt[host] = System.currentTimeMillis()
            }
            return SafeHttpClient.getBytesDetailed(
                baseClient = client,
                url = url,
                maxBytes = RecommendManager.MAX_FEED_BYTES,
                accept = accept,
                headers = mapOf(
                    "User-Agent" to RecommendManager.USER_AGENT,
                    "Accept-Language" to "en-US,en;q=0.8,zh-CN;q=0.6",
                ),
                isOnline = isOnline,
            )
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_SEC = 8L
        const val READ_TIMEOUT_SEC = 15L
        const val WRITE_TIMEOUT_SEC = 6L
        const val CALL_TIMEOUT_SEC = 25L
        const val ARXIV_HOST_MIN_GAP_MS = 3_000L

        private val hostLocks = ConcurrentHashMap<String, ReentrantLock>()
        private val hostLastAt = ConcurrentHashMap<String, Long>()

        internal fun hostOf(url: String): String = try {
            URI(url).host?.lowercase().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }
}

sealed class RecommendAiResult {
    data class Success(val summary: String) : RecommendAiResult()
    data object NotConfigured : RecommendAiResult()
    data class Failure(val message: String) : RecommendAiResult()
}

/** AI 要点批量生成结果（供状态条/Coordinator 汇报） */
data class BriefGenerationResult(
    val attempted: Int = 0,
    val succeeded: Int = 0,
    val failed: Int = 0,
    val aborted: Boolean = false,
    val skippedReason: String? = null,
    val message: String? = null,
)

/** AI 要点请求异常：fatal=true（401/403/429 鉴权/限流）时中止整轮循环只报一次 */
class BriefAiCallException(message: String, val fatal: Boolean = false) : Exception(message)

data class SourceRefreshOutcome(
    val sourceName: String,
    val fetched: Int,
    val added: Int,
    val error: String?,
)

data class RecommendRefreshResult(
    val added: Int,
    val fetched: Int,
    val succeededSources: Int,
    val failedSources: Int,
    val errors: List<String>,
    val perSource: List<SourceRefreshOutcome>,
    val cleared: Boolean = false,
    val notice: String? = null,
) {
    val message: String
        get() = when {
            notice != null -> notice
            cleared -> "数据已清空，本次刷新已停止"
            succeededSources == 0 && failedSources == 0 -> "没有启用的推荐源，请先在设置中启用"
            failedSources > 0 && succeededSources == 0 ->
                "刷新失败：${errors.joinToString("；").ifBlank { "网络不可用或请求被拒绝" }}"
            failedSources > 0 && added > 0 ->
                "已更新 $added 条推荐（$failedSources 个来源失败：${errors.joinToString("；")}）"
            failedSources > 0 ->
                "刷新完成，暂无新增（$failedSources 个来源失败：${errors.joinToString("；")}）"
            added > 0 -> "已更新 $added 条推荐"
            else -> "刷新完成，暂未发现新的匹配内容"
        }

    val kind: MessageKind
        get() = when {
            notice != null -> MessageKind.INFO
            cleared -> MessageKind.INFO
            succeededSources == 0 && failedSources == 0 -> MessageKind.WARNING
            failedSources > 0 && succeededSources == 0 -> MessageKind.ERROR
            failedSources > 0 -> MessageKind.WARNING
            else -> MessageKind.SUCCESS
        }
}

data class RecommendImportResult(
    val article: Article?,
    val inserted: Boolean,
    val alreadyInLibrary: Boolean,
    val message: String,
    val kind: MessageKind,
)

/** 受控批量写入结果：skipped=true 表示源被删/停用或清空数据导致代次变化，旧响应被静默丢弃 */
data class RecommendWriteOutcome(
    val added: Int,
    val skipped: Boolean,
)

sealed class AddFeedSourceResult {
    data class Success(val source: FeedSource) : AddFeedSourceResult()
    data class Invalid(val message: String) : AddFeedSourceResult()
}

data class AiSummaryOutcome(
    val summary: String?,
    val message: String,
    val kind: MessageKind,
)

/**
 * 每日推荐引擎：
 * - 标签权重：从 articles.tags 统计高频科研标签（已读 +0.5 / 标星 +1.0 加成）写入 tag_weights；
 *   库内无标签时回退 battery / electrochemistry / materials；设置中关注关键词可覆盖；
 * - 拉取：arXiv Atom / OpenAlex JSON / Crossref JSON / 自定义 RSS、Atom，全部经 [FeedFetcher]（SafeHttpClient）；
 * - 写库时同步生成本地 brief（extract/native/no_abstract），AI 中文要点刷新后异步独立 briefLock 生成；
 * - 刷新失败按 kind 编码写入 feed_sources.last_attempt_at/last_error，单源失败不阻塞他源，取消不记失败；
 * - 一键转入收藏：幂等写入 articles（item_type=article，来源「推荐 · 源名」），ai/native 写中文要点 summary。
 */
class RecommendManager(
    private val store: RecommendStore,
    private val fetcher: FeedFetcher,
    private val keywordsOverride: () -> String = { "" },
    private val aiProvider: ((Recommendation) -> RecommendAiResult)? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val translateTitles: ((List<String>) -> String?)? = null,
    private val briefProvider: ((String, String, Long) -> String?)? = null,
    private val briefReady: () -> Boolean = { briefProvider != null },
    private val autoBriefEnabled: () -> Boolean = { true },
    private val briefModel: () -> String = { "" },
    private val retryDelay: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    /** AI 配置版本指纹（就绪状态 + BaseURL/Key/模型等；用于在途响应失效检查） */
    private val briefConfigVersion: () -> String = {
        (if (briefReady()) "ready" else "not_ready") + "|" + briefModel()
    },
) {
    companion object {
        // Settings and the recommendation tab create different managers for the same database.
        private val refreshLock = Mutex()
        private val briefLock = Mutex()
        private val busyBriefIds: MutableSet<Long> = ConcurrentHashMap.newKeySet()
        const val MAX_FEED_BYTES = 2L * 1024 * 1024
        const val MAX_ITEMS_STORED_PER_SOURCE = 20
        const val MAX_TAG_WEIGHTS = 12
        const val USER_AGENT = "XinZhiShi/3.0 (Android; research reader)"
        const val TAG_WEIGHT_BASE = 1.0
        const val TAG_WEIGHT_READ_BONUS = 0.5
        const val TAG_WEIGHT_STARRED_BONUS = 1.0
        const val MSG_PLAINTEXT_HTTP = "本应用禁用明文 HTTP，请使用 HTTPS 地址"
        const val BRIEF_AI_TIMEOUT_SEC = 30L
        const val MSG_NO_KEY_BRIEF = "未配置 AI Key，已跳过中文要点生成"
    }

    /**
     * 标签权重计算（纯函数）：
     * 每条收藏的每个标签累加基础 1.0 + 已读 0.5 + 标星 1.0；大小写不敏感合并；
     * 库内暂无任何标签时回退温和默认科研词（各 1.0）；结果按权重降序（同权重保留首次出现顺序）。
     */
    fun computeTagWeights(stats: List<ArticleTagStat>): Map<String, Double> {
        val totals = LinkedHashMap<String, Double>()
        for (stat in stats) {
            val bonus = TAG_WEIGHT_BASE +
                (if (stat.isRead) TAG_WEIGHT_READ_BONUS else 0.0) +
                (if (stat.isStarred) TAG_WEIGHT_STARRED_BONUS else 0.0)
            for (raw in stat.tags) {
                val tag = raw.trim()
                if (tag.isEmpty()) continue
                val key = totals.keys.firstOrNull { it.equals(tag, ignoreCase = true) } ?: tag
                totals[key] = (totals[key] ?: 0.0) + bonus
            }
        }
        if (totals.isEmpty()) {
            for (keyword in FeedParser.DEFAULT_QUERY_KEYWORDS) totals[keyword] = 1.0
        }
        return totals.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value })
            .associate { it.key to it.value }
    }

    fun updateTagWeights(now: Long = clock()): List<TagWeight> =
        updateTagWeightsIfCurrent(store.recommendDataGeneration(), now).orEmpty()

    private fun updateTagWeightsIfCurrent(expectedGeneration: Long, now: Long): List<TagWeight>? {
        val map = computeTagWeights(store.listArticleTagStats())
        val weights = map.entries.take(MAX_TAG_WEIGHTS).map { TagWeight(it.key, it.value, now) }
        if (!store.replaceTagWeightsIfCurrent(expectedGeneration, weights)) return null
        return weights
    }

    /** 当前生效的关注标签：设置关键词覆盖优先，其次 tag_weights（按权重），最后默认科研词 */
    fun activeInterestTags(
        weights: List<TagWeight> = store.listTagWeights(),
        overrideRaw: String = keywordsOverride(),
    ): List<String> {
        val overridden = FeedParser.normalizeKeywordList(overrideRaw)
        if (overridden.isNotEmpty()) return overridden
        val fromWeights = weights.sortedByDescending { it.weight }
            .map { it.tagName.trim() }
            .filter { it.isNotEmpty() }
        if (fromWeights.isNotEmpty()) return fromWeights.take(MAX_TAG_WEIGHTS)
        return FeedParser.DEFAULT_QUERY_KEYWORDS
    }

    /**
     * 刷新启用的推荐源；按 external_id 去重；每个来源独立失败并如实回报错误。
     * @param sourceIds 仅刷新指定源（null=全部启用源；自动刷新由 Coordinator 传入到期源集合）
     * @param onProgress 每完成一个源回调 (已完成数, 总数, 源名)
     */
    suspend fun refreshEnabled(
        sourceIds: Set<Long>? = null,
        onProgress: ((Int, Int, String) -> Unit)? = null,
    ): RecommendRefreshResult {
        // 在任何网络请求前记录数据代次：清空数据后旧响应一律不写回
        val expectedGeneration = store.recommendDataGeneration()
        return withContext(Dispatchers.IO) {
            refreshCurrent(expectedGeneration, sourceIds, onProgress)
        }
    }

    private suspend fun refreshCurrent(
        expectedGeneration: Long,
        sourceIds: Set<Long>?,
        onProgress: ((Int, Int, String) -> Unit)?,
    ): RecommendRefreshResult = refreshLock.withLock {
        val cleared = RecommendRefreshResult(0, 0, 0, 0, emptyList(), emptyList(), cleared = true)
        if (store.recommendDataGeneration() != expectedGeneration) return@withLock cleared
        val now = clock()
        val deadline = now + RecommendRefreshPolicy.RUN_BUDGET_MS
        val weights = updateTagWeightsIfCurrent(expectedGeneration, now) ?: return@withLock cleared
        val interests = activeInterestTags(weights)
        val byTag = weights.associate { it.tagName to it.weight }
        val terms = FeedParser.apiQueryTerms(interests)
        val enabled = store.listFeedSources().filter { it.enabled }
        val targets = if (sourceIds == null) enabled else enabled.filter { it.id in sourceIds }
        if (targets.isEmpty()) {
            return@withLock RecommendRefreshResult(0, 0, 0, 0, emptyList(), emptyList())
        }
        val permits = Semaphore(3)
        val total = targets.size
        val done = AtomicInteger(0)
        val outcomes = coroutineScope {
            targets.map { source ->
                async {
                    val outcome = permits.withPermit {
                        refreshSource(source, terms, interests, byTag, expectedGeneration, deadline)
                    }
                    val d = done.incrementAndGet()
                    try {
                        onProgress?.invoke(d, total, source.name)
                    } catch (_: Exception) {
                    }
                    outcome
                }
            }.awaitAll()
        }
        if (store.recommendDataGeneration() != expectedGeneration) return@withLock cleared
        val errors = outcomes.mapNotNull { it.error }
        RecommendRefreshResult(
            added = outcomes.sumOf { it.added }, fetched = outcomes.sumOf { it.fetched },
            succeededSources = outcomes.size - errors.size, failedSources = errors.size,
            errors = errors, perSource = outcomes,
        )
    }

    private suspend fun refreshSource(
        source: FeedSource,
        terms: List<String>,
        interests: List<String>,
        byTag: Map<String, Double>,
        expectedGeneration: Long,
        deadline: Long,
    ): SourceRefreshOutcome {
        val skipped = SourceRefreshOutcome(source.name, 0, 0, null)
        if (store.recommendDataGeneration() != expectedGeneration) return skipped
        var lastKind = "parse"
        var lastDetail = ""
        var lastCode: Int? = null
        var lastRetryAfter: Long? = null
        return try {
            val url = FeedParser.buildRequestUrl(source, terms, MAX_ITEMS_STORED_PER_SOURCE)
            if (!url.startsWith("https://", true) || !SafeNetworkPolicy.isAllowedUrl(url)) {
                return recordFailure(
                    source, expectedGeneration, "policy", "地址被安全策略拒绝", null, clock(),
                )
            }
            val accept = acceptFor(source.type)
            var items: List<FeedItem>? = null
            var attempt = 0
            while (items == null) {
                if (clock() > deadline) {
                    lastKind = "timeout"
                    lastDetail = "本轮刷新超出 60 秒预算，下次自动重试"
                    lastCode = null
                    break
                }
                val result: FetchResult = try {
                    fetcher.fetchDetailed(url, accept)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FetchResult.Err("offline", null, e.message ?: "请求失败")
                }
                when (result) {
                    is FetchResult.Ok -> {
                        try {
                            items = FeedParser.parse(source.type, result.bytes, MAX_ITEMS_STORED_PER_SOURCE)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            lastKind = "parse"
                            lastCode = result.httpCode
                            lastDetail = e.message ?: "内容无法解析"
                            lastRetryAfter = null
                        }
                    }
                    is FetchResult.Err -> {
                        lastKind = result.kind
                        lastCode = result.httpCode
                        lastDetail = result.detail
                        lastRetryAfter = result.retryAfterSeconds
                    }
                }
                if (items != null) break
                val delayMs = if (attempt < RecommendRefreshPolicy.MAX_RETRIES) {
                    RecommendRefreshPolicy.retryDelayMs(attempt + 1, lastKind, lastRetryAfter)
                } else {
                    null
                }
                if (delayMs == null) break
                attempt++
                try {
                    retryDelay(delayMs)
                } catch (e: CancellationException) {
                    throw e
                }
            }
            if (items == null) {
                return recordFailure(
                    source, expectedGeneration, lastKind, lastDetail, lastCode, clock(),
                )
            }
            if (store.recommendDataGeneration() != expectedGeneration) return skipped
            val candidates = items.distinctBy { it.externalId.ifBlank { it.url } }.mapNotNull { item ->
                val safeUrl = FeedParser.sanitizeUrl(item.url) ?: return@mapNotNull null
                val externalId = item.externalId.trim().ifBlank { safeUrl }
                if (store.recommendationExists(externalId)) return@mapNotNull null
                val tags = FeedParser.matchTags(item.title + " " + item.description, interests)
                RecommendZh.enrich(
                    Recommendation(
                        id = 0, sourceId = source.id, externalId = externalId,
                        title = item.title, description = item.description, url = safeUrl,
                        publishedAt = item.publishedAt, matchTags = tags, aiSummary = null,
                        isRead = false, isStarred = false, importedToLibrary = false,
                        createdAt = clock(), sourceName = source.name, sourceType = source.type,
                    ),
                )
            }
            val ranked = RecommendZh.rank(candidates, byTag, clock())
            if (store.recommendDataGeneration() != expectedGeneration) return skipped
            val write = store.writeRecommendationsForSource(
                expectedGeneration, source.id, clock(), translateNew(ranked),
            )
            if (write.skipped) return skipped
            SourceRefreshOutcome(source.name, items.size, write.added, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = (e as? FeedParseException)?.message ?: e.message ?: "请求或写入失败"
            recordFailure(source, expectedGeneration, "parse", reason, null, clock())
        }
    }

    private fun recordFailure(
        source: FeedSource,
        expectedGeneration: Long,
        kind: String,
        detail: String,
        httpCode: Int?,
        attemptAt: Long,
    ): SourceRefreshOutcome {
        val encoded = RecommendRefreshPolicy.encodeError(kind, detail, httpCode)
        store.recordSourceAttempt(expectedGeneration, source.id, attemptAt, encoded)
        val readable = encoded.substringAfter('|', RecommendRefreshPolicy.readableMessage(kind, httpCode))
        return SourceRefreshOutcome(source.name, 0, 0, "${source.name}：$readable")
    }

    private fun translateNew(items: List<Recommendation>): List<Recommendation> {
        val translate = translateTitles ?: return items
        val english = items.filter { it.lang == "en" }.take(MAX_ITEMS_STORED_PER_SOURCE)
        if (english.isEmpty()) return items
        val translations = try {
            val response = translate(english.map { it.title }) ?: return items
            RecommendZh.translations(response, english.size)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return items
        }
        val byId = translations.entries.associate { (index, title) -> english[index].externalId to title }
        return items.map { rec ->
            val title = byId[rec.externalId]
            if (title == null) rec else rec.copy(titleZh = title, zhKind = RecommendZhKind.AI)
        }
    }

    private fun acceptFor(type: String): String = when (type.trim().lowercase()) {
        "arxiv" -> "application/atom+xml, application/xml;q=0.9, */*;q=0.8"
        "openalex", "crossref" -> "application/json"
        else -> "application/rss+xml, application/atom+xml, application/xml;q=0.9, */*;q=0.8"
    }

    // ------------------------------------------------------------------
    // AI 中文要点（独立 briefLock，不占 refreshLock；刷新完成后前台异步调用）
    // ------------------------------------------------------------------

    private fun safeBriefReady(): Boolean = try {
        briefReady()
    } catch (_: Exception) {
        false
    }

    private fun safeAutoBriefEnabled(): Boolean = try {
        autoBriefEnabled()
    } catch (_: Exception) {
        true
    }

    private fun currentBriefModel(): String? = try {
        briefModel().trim().takeIf { it.isNotEmpty() }
    } catch (_: Exception) {
        null
    }

    private data class BriefRequestConfig(val version: String, val model: String?)

    private fun captureBriefConfig(): BriefRequestConfig? {
        if (!safeBriefReady()) return null
        val version = try {
            briefConfigVersion()
        } catch (_: Exception) {
            return null
        }
        return BriefRequestConfig(version, currentBriefModel())
    }

    private fun isBriefConfigCurrent(config: BriefRequestConfig, requireAutoEnabled: Boolean = false): Boolean {
        if (!safeBriefReady()) return false
        if (requireAutoEnabled && !safeAutoBriefEnabled()) return false
        val version = try {
            briefConfigVersion()
        } catch (_: Exception) {
            return false
        }
        return version == config.version && currentBriefModel() == config.model
    }

    /**
     * 自动批量生成待处理中文要点（全局每次最多 8 条、每批 ≤4 条、顺序 30s 超时、attempts<2）：
     * - 无 Key / 关开关 → 0 请求；无摘要/no_abstract 0 请求；
     * - 401/403/429（BriefAiCallException.fatal）中止整个循环并只报 1 次；
     * - 解析不通过仅该条失败（attempts+1），保留本地版本；
     * - 代次变化的在途结果静默丢弃。
     */
    suspend fun generatePendingBriefs(
        limit: Int = RecommendBrief.MAX_AUTO_AI_BATCH_TOTAL,
        onProgress: ((Int, Int) -> Unit)? = null,
    ): BriefGenerationResult {
        val provider = briefProvider
        if (provider == null || !safeBriefReady()) {
            return BriefGenerationResult(skippedReason = "not_configured", message = MSG_NO_KEY_BRIEF)
        }
        if (!safeAutoBriefEnabled()) {
            return BriefGenerationResult(skippedReason = "disabled", message = "自动生成中文要点已关闭")
        }
        if (!briefLock.tryLock()) {
            return BriefGenerationResult(skippedReason = "busy", message = "正在生成中文要点，请稍候")
        }
        try {
            return withContext(Dispatchers.IO) {
                val cap = limit.coerceIn(1, RecommendBrief.MAX_AUTO_AI_BATCH_TOTAL)
                val expectedGeneration = store.recommendDataGeneration()
                val pending = store.listPendingBriefs(200)
                    .filter { RecommendBrief.canAttemptAi(it) && !busyBriefIds.contains(it.id) }
                if (pending.isEmpty()) {
                    return@withContext BriefGenerationResult(skippedReason = "empty")
                }
                val initialConfig = captureBriefConfig()
                    ?: return@withContext BriefGenerationResult(skippedReason = "not_configured", message = MSG_NO_KEY_BRIEF)
                val weights = store.listTagWeights()
                val ranked = RecommendZh.rank(
                    pending, weights.associate { it.tagName to it.weight }, clock(),
                )
                val selected = ranked.take(cap)
                val ids = selected.map { it.id }.toSet()
                busyBriefIds.addAll(ids)
                try {
                    runBriefBatches(provider, expectedGeneration, selected, initialConfig, onProgress)
                } finally {
                    busyBriefIds.removeAll(ids)
                }
            }
        } finally {
            briefLock.unlock()
        }
    }

    private suspend fun runBriefBatches(
        provider: (String, String, Long) -> String?,
        expectedGeneration: Long,
        items: List<Recommendation>,
        initialConfig: BriefRequestConfig,
        onProgress: ((Int, Int) -> Unit)?,
    ): BriefGenerationResult {
        val total = items.size
        var attempted = 0
        var succeeded = 0
        var failed = 0
        var done = 0
        var aborted = false
        var fatalMessage: String? = null
        var skippedReason: String? = null
        var configChanged = false
        try {
            onProgress?.invoke(0, total)
        } catch (_: Exception) {
        }
        for (chunk in items.chunked(RecommendBrief.MAX_AI_PER_REQUEST)) {
            if (store.recommendDataGeneration() != expectedGeneration) {
                aborted = true
                break
            }
            if (!isBriefConfigCurrent(initialConfig, requireAutoEnabled = true)) {
                aborted = true
                configChanged = true
                break
            }
            val input = RecommendBrief.buildAiUserInput(chunk)
            var response: String? = null
            var fatal: String? = null
            var softError: String? = null
            try {
                response = provider(RecommendBrief.AI_SYSTEM_PROMPT, input, BRIEF_AI_TIMEOUT_SEC)
            } catch (e: CancellationException) {
                throw e
            } catch (e: BriefAiCallException) {
                if (e.fatal) fatal = e.message ?: "AI 鉴权或限流失败" else softError = e.message ?: "AI 请求失败"
            } catch (e: Exception) {
                softError = e.message ?: "AI 请求失败"
            }
            // 配置在请求/生成期间发生变更（撤销、切换模型/Key/BaseURL、关闭自动开关）：丢弃本轮结果，不写库
            if (!isBriefConfigCurrent(initialConfig, requireAutoEnabled = true)) {
                aborted = true
                configChanged = true
                break
            }
            if (fatal != null) {
                aborted = true
                fatalMessage = fatal
                for (rec in chunk) {
                    attempted++
                    failed++
                    store.markBriefAttemptIfCurrent(expectedGeneration, rec.id, rec.externalId)
                    done++
                    try {
                        onProgress?.invoke(done, total)
                    } catch (_: Exception) {
                    }
                }
                break
            }
            if (response == null) {
                if (softError == null) {
                    // provider 返回 null：未配置 / 开关关闭，不记失败
                    skippedReason = "not_configured"
                    if (fatalMessage == null) fatalMessage = null
                    break
                }
                for (rec in chunk) {
                    attempted++
                    failed++
                    store.markBriefAttemptIfCurrent(expectedGeneration, rec.id, rec.externalId)
                    done++
                }
                if (fatalMessage == null) fatalMessage = softError
                try {
                    onProgress?.invoke(done, total)
                } catch (_: Exception) {
                }
                continue
            }
            val parsed = try {
                RecommendBrief.parseAiBatch(response, chunk)
            } catch (_: Exception) {
                emptyMap()
            }
            if (!isBriefConfigCurrent(initialConfig, requireAutoEnabled = true)) {
                aborted = true
                configChanged = true
                break
            }
            val atMs = clock()
            val model = initialConfig.model
            for ((index, rec) in chunk.withIndex()) {
                if (store.recommendDataGeneration() != expectedGeneration) {
                    aborted = true
                    break
                }
                if (!isBriefConfigCurrent(initialConfig, requireAutoEnabled = true)) {
                    aborted = true
                    configChanged = true
                    break
                }
                attempted++
                val brief = parsed[index]
                if (brief != null) {
                    val ok = store.updateRecommendationBriefIfCurrent(
                        expectedGeneration, rec.id, rec.externalId,
                        brief.content, brief.purpose, brief.titleZh, model, atMs,
                    )
                    if (ok) succeeded++ else failed++
                } else {
                    store.markBriefAttemptIfCurrent(expectedGeneration, rec.id, rec.externalId)
                    failed++
                }
                done++
                try {
                    onProgress?.invoke(done, total)
                } catch (_: Exception) {
                }
            }
            if (aborted) break
        }
        val message = when {
            configChanged -> "AI 配置已变更，本轮要点生成已取消，已保留本地摘要"
            aborted && fatalMessage != null -> "中文要点生成失败：$fatalMessage，已保留本地摘要"
            fatalMessage != null -> "中文要点生成失败：$fatalMessage，已保留本地摘要"
            succeeded > 0 && failed > 0 -> "已生成 $succeeded 条中文要点，$failed 条未通过校验已保留本地摘要"
            succeeded > 0 -> "已为 $succeeded 条生成中文要点"
            failed > 0 -> "中文要点生成失败，已保留本地摘要"
            else -> null
        }
        return BriefGenerationResult(
            attempted = attempted,
            succeeded = succeeded,
            failed = failed,
            aborted = aborted,
            skippedReason = if (configChanged) "config_changed" else skippedReason,
            message = message,
        )
    }

    /** 单条手动生成/重新生成中文要点（不受 8 条限制，重置 attempts；无摘要严禁调用 AI） */
    suspend fun generateBrief(recommendationId: Long, force: Boolean = true): AiSummaryOutcome {
        val provider = briefProvider
        if (provider == null || !safeBriefReady()) {
            return AiSummaryOutcome(null, MSG_NO_KEY_BRIEF, MessageKind.WARNING)
        }
        if (!busyBriefIds.add(recommendationId)) {
            return AiSummaryOutcome(null, "正在生成中文要点，请稍候", MessageKind.INFO)
        }
        try {
            return withContext(Dispatchers.IO) {
                val rec = store.getRecommendation(recommendationId)
                    ?: return@withContext AiSummaryOutcome(null, "推荐不存在", MessageKind.ERROR)
                if (!RecommendBrief.eligibleForManual(rec)) {
                    return@withContext AiSummaryOutcome(
                        null, "来源未提供摘要或摘要过短，不调用 AI 生成要点", MessageKind.WARNING,
                    )
                }
                if (!force && rec.briefKind == RecommendBriefKind.AI) {
                    return@withContext AiSummaryOutcome(rec.briefContent, "已有 AI 中文要点", MessageKind.INFO)
                }
                if (!briefLock.tryLock()) {
                    return@withContext AiSummaryOutcome(null, "正在生成中文要点，请稍候", MessageKind.INFO)
                }
                try {
                    val expectedGeneration = store.recommendDataGeneration()
                    val requestConfig = captureBriefConfig()
                        ?: return@withContext AiSummaryOutcome(null, MSG_NO_KEY_BRIEF, MessageKind.WARNING)
                    store.resetRecommendationBriefAttempts(expectedGeneration, rec.id, rec.externalId)
                    val input = RecommendBrief.buildAiUserInput(listOf(rec))
                    val response: String? = try {
                        provider(RecommendBrief.AI_SYSTEM_PROMPT, input, BRIEF_AI_TIMEOUT_SEC)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        store.markBriefAttemptIfCurrent(expectedGeneration, rec.id, rec.externalId)
                        return@withContext AiSummaryOutcome(
                            null, "中文要点生成失败：${e.message ?: "AI 请求失败"}，已保留本地摘要", MessageKind.ERROR,
                        )
                    }
                    if (!isBriefConfigCurrent(requestConfig, requireAutoEnabled = false)) {
                        return@withContext AiSummaryOutcome(
                            null, "AI 配置已变更，本次结果未保存", MessageKind.WARNING,
                        )
                    }
                    if (response == null) {
                        return@withContext AiSummaryOutcome(null, MSG_NO_KEY_BRIEF, MessageKind.WARNING)
                    }
                    val brief = RecommendBrief.parseAiBatch(response, listOf(rec))[0]
                    if (brief == null) {
                        store.markBriefAttemptIfCurrent(expectedGeneration, rec.id, rec.externalId)
                        return@withContext AiSummaryOutcome(
                            null, "AI 结果未通过校验，已保留本地摘要", MessageKind.ERROR,
                        )
                    }
                    val ok = store.updateRecommendationBriefIfCurrent(
                        expectedGeneration, rec.id, rec.externalId,
                        brief.content, brief.purpose, brief.titleZh, requestConfig.model, clock(),
                    )
                    if (!ok) {
                        return@withContext AiSummaryOutcome(null, "数据已变化，本次结果未保存", MessageKind.WARNING)
                    }
                    AiSummaryOutcome(brief.content, "已生成中文要点", MessageKind.SUCCESS)
                } finally {
                    briefLock.unlock()
                }
            }
        } finally {
            busyBriefIds.remove(recommendationId)
        }
    }

    // ------------------------------------------------------------------
    // 转入收藏 / 自定义源 / 已读星标 / 旧 AI 摘要兼容
    // ------------------------------------------------------------------

    /**
     * 一键转入收藏（幂等）：
     * - 已收藏过：不重复插入，直接返回已收藏；
     * - 若 imported_to_library=1 但收藏库内已不存在该 URL（如收藏被删除后残留），允许重新导入；
     * - URL 已在收藏库：直接把推荐标记为已收藏并如实提示，不插重复文章；
     * - 否则写入 articles（item_type='article'，account='推荐 · 源名'）并标记 imported_to_library=1。
     */
    suspend fun importToLibrary(recommendationId: Long, now: Long = clock()): RecommendImportResult {
        val expectedGeneration = store.recommendDataGeneration()
        return withContext(Dispatchers.IO) { importCurrent(recommendationId, expectedGeneration, now) }
    }

    private fun importCurrent(recommendationId: Long, expectedGeneration: Long, now: Long): RecommendImportResult {
        val rec = store.getRecommendation(recommendationId)
            ?: return RecommendImportResult(null, false, false, "推荐不存在", MessageKind.ERROR)
        if (FeedParser.sanitizeUrl(rec.url) == null) {
            return RecommendImportResult(null, false, false, "链接不安全，已拒绝转入收藏", MessageKind.ERROR)
        }
        val sourceLabel = "推荐 · ${rec.sourceName.ifBlank { rec.badge }}"
        val outcome = store.importRecommendationToLibrary(expectedGeneration, rec, sourceLabel, now)
        val article = outcome.article
        return when {
            article == null -> RecommendImportResult(null, false, false, "保存失败，请重试", MessageKind.ERROR)
            outcome.alreadyInLibrary -> RecommendImportResult(
                article = article,
                inserted = false,
                alreadyInLibrary = true,
                message = if (outcome.alreadyImported) "已收藏过，无需重复转入" else "链接已在收藏库中，已标记为已收藏",
                kind = MessageKind.INFO,
            )
            else -> RecommendImportResult(
                article = article,
                inserted = true,
                alreadyInLibrary = false,
                message = "已转入收藏：${article.title.take(18)}",
                kind = MessageKind.SUCCESS,
            )
        }
    }

    /** 新增自定义 RSS / Atom 源：校验名称、仅 https 公网地址（与禁明文策略一致）与重复 */
    fun addCustomSource(name: String, rawUrl: String, now: Long = clock()): AddFeedSourceResult {
        val safeName = name.trim()
        if (safeName.isEmpty()) return AddFeedSourceResult.Invalid("请输入推荐源名称")
        if (safeName.length > 60) return AddFeedSourceResult.Invalid("推荐源名称不能超过 60 个字符")
        val url = rawUrl.trim()
        if (url.isEmpty()) return AddFeedSourceResult.Invalid("请输入 RSS / Atom 地址")
        if (url.startsWith("http://", ignoreCase = true)) {
            return AddFeedSourceResult.Invalid(MSG_PLAINTEXT_HTTP)
        }
        val safeUrl = FeedParser.sanitizeUrl(url)
            ?: return AddFeedSourceResult.Invalid("请输入合法的 https 公网地址（已拒绝内网、本地或非法协议地址）")
        if (!safeUrl.startsWith("https://", ignoreCase = true)) {
            return AddFeedSourceResult.Invalid(MSG_PLAINTEXT_HTTP)
        }
        if (store.listFeedSources().any { it.url.equals(safeUrl, ignoreCase = true) }) {
            return AddFeedSourceResult.Invalid("该推荐源已存在")
        }
        val type = if (safeUrl.contains("atom", ignoreCase = true) || safeName.contains("atom", ignoreCase = true)) {
            "atom"
        } else {
            "rss"
        }
        return AddFeedSourceResult.Success(store.addFeedSource(safeName, type, safeUrl, now))
    }

    fun deleteCustomSource(id: Long): Boolean = store.deleteCustomFeedSource(id)

    fun setRead(id: Long, read: Boolean): Boolean = store.setRecommendationRead(id, read)

    fun setStarred(id: Long, starred: Boolean): Boolean = store.setRecommendationStarred(id, starred)

    /**
     * 旧版单条 AI 简介（仅保留方法签名兼容历史测试/调用，不再被新 UI 或新刷新链路使用）：
     * 未配置 AI Key 时返回诚实跳过提示，不写入任何伪造摘要；已有摘要不重复请求。
     */
    suspend fun generateAiSummary(recommendationId: Long): AiSummaryOutcome = withContext(Dispatchers.IO) {
        val rec = store.getRecommendation(recommendationId)
            ?: return@withContext AiSummaryOutcome(null, "推荐不存在", MessageKind.ERROR)
        if (!rec.aiSummary.isNullOrBlank()) {
            return@withContext AiSummaryOutcome(rec.aiSummary, "已有 AI 摘要", MessageKind.INFO)
        }
        val provider = aiProvider
            ?: return@withContext AiSummaryOutcome(null, "未配置 AI Key，已跳过 AI 摘要", MessageKind.WARNING)
        val result = try {
            provider(rec)
        } catch (e: Exception) {
            RecommendAiResult.Failure(e.message ?: "AI 请求失败")
        }
        return@withContext when (result) {
            is RecommendAiResult.Success -> {
                val summary = result.summary.trim()
                if (summary.isEmpty()) {
                    AiSummaryOutcome(null, "AI 摘要生成失败：返回为空", MessageKind.ERROR)
                } else {
                    store.setRecommendationAiSummary(rec.id, summary)
                    AiSummaryOutcome(summary, "已生成 AI 摘要", MessageKind.SUCCESS)
                }
            }
            RecommendAiResult.NotConfigured ->
                AiSummaryOutcome(null, "未配置 AI Key，已跳过 AI 摘要", MessageKind.WARNING)
            is RecommendAiResult.Failure ->
                AiSummaryOutcome(null, "AI 摘要生成失败：${result.message}", MessageKind.ERROR)
        }
    }
}
