package com.xinzhishi.app.data

/**
 * 推荐刷新策略纯函数（无 Android 依赖，可 JVM 单测）：
 * - 统一 6h 自动刷新阈值、30min 失败最小重试间隔（硬失败 24h）；
 * - 健康状态推导 >24h 黄 />72h 红；错误编码/脱敏/中文文案；重试退避；
 * - 设置页更新节奏文案。
 */
object RecommendRefreshPolicy {
    const val AUTO_TTL_MS = 6L * 60 * 60 * 1000
    const val FAILURE_MIN_RETRY_MS = 30L * 60 * 1000
    const val HARD_FAILURE_RETRY_MS = 24L * 60 * 60 * 1000
    const val STALE_WARN_MS = 24L * 60 * 60 * 1000
    const val STALE_EXPIRED_MS = 72L * 60 * 60 * 1000
    const val FOREGROUND_DEBOUNCE_MS = 30L * 60 * 1000
    const val AUTO_MIN_INTERVAL_MS = 10L * 60 * 1000
    const val MANUAL_DEDUP_MS = 30_000L
    const val RUN_BUDGET_MS = 60_000L
    const val PERIODIC_INTERVAL_MS = 6L * 60 * 60 * 1000
    const val PERIODIC_FLEX_MS = 60L * 60 * 1000
    const val COLD_START_DELAY_MS = 2_000L
    const val MAX_ERROR_DETAIL_CHARS = 120
    const val PER_SOURCE_TIMEOUT_MS = 25_000L

    /**
     * 历史脏日期/未来日期统一显示规则（P1-2）：
     * - 任何时间显示都不得出现未来时间：所有展示时间都钳制到 ≤ now；
     * - 推荐条目发布日期：published_at 若为未来（> now）或非法，则回退到 created_at；
     *   否则取 min(published_at, created_at)（与「历史未来日期不改库、显示钳制」一致）。
     */
    fun clampDisplayTimestamp(ms: Long?, now: Long): Long? {
        if (ms == null || ms <= 0L) return null
        return if (ms > now) now else ms
    }

    fun effectiveDisplayTime(publishedAt: Long?, createdAt: Long, now: Long): Long? {
        val created = if (createdAt > 0L) minOf(createdAt, now) else null
        val published = publishedAt?.takeIf { it > 0L && it <= now }
        return when {
            published != null -> if (created != null && created < published) created else published
            created != null -> created
            else -> null
        }
    }

    /**
     * 设置页每源「最近条目」聚合 SQL：过滤/回退未来脏日期（不修改旧数据）：
     * - published_at 合法且 ≤ now：取 min(published_at, created_at)（created_at 非法则取 published_at）；
     * - published_at 为空或 > now：回退到 created_at（若仍 > now 则显示 now）；
     * - 两者都不可用时返回 NULL（UI 显示「—」）。
     * 绑定参数顺序：[now, now, now]。
     */
    const val LATEST_ITEM_SQL =
        "SELECT source_id, MAX(CASE " +
            "WHEN published_at IS NOT NULL AND published_at > 0 AND published_at <= ? THEN " +
            "CASE WHEN created_at > 0 AND created_at < published_at THEN created_at ELSE published_at END " +
            "WHEN created_at IS NOT NULL AND created_at > 0 THEN " +
            "CASE WHEN created_at > ? THEN ? ELSE created_at END " +
            "ELSE NULL END) AS latest_at " +
            "FROM recommendations GROUP BY source_id"
    const val CONNECT_TIMEOUT_SEC = 8L
    const val READ_TIMEOUT_SEC = 15L
    const val WRITE_TIMEOUT_SEC = 6L
    const val CALL_TIMEOUT_SEC = 25L
    const val MAX_RETRIES = 2
    const val RETRY_AFTER_CAP_SECONDS = 20L

    val RETRYABLE_KINDS = setOf("timeout", "offline", "dns", "http_5xx", "http_429", "parse")
    val HARD_FAILURE_KINDS = setOf("http_4xx", "not_feed", "too_large", "policy")

    /** 状态推导（零多余列）：从未 / 失败 / 成功（按年龄 >24h 黄 / >72h 红） */
    fun healthOf(source: FeedSource, now: Long): SourceHealth {
        val lastAttempt = source.lastAttemptAt
        val lastFetched = source.lastFetchedAt
        if (lastAttempt == null && lastFetched == null) return SourceHealth.NEVER
        if (source.lastError != null && (lastFetched == null || (lastAttempt ?: 0L) >= lastFetched)) {
            return SourceHealth.ERROR
        }
        val age = if (lastFetched != null) now - lastFetched else Long.MAX_VALUE
        return when {
            age > STALE_EXPIRED_MS -> SourceHealth.STALE_EXPIRED
            age > STALE_WARN_MS -> SourceHealth.STALE_WARN
            else -> SourceHealth.OK
        }
    }

    fun isPermanentFailure(kind: String?): Boolean = kind in HARD_FAILURE_KINDS

    /**
     * 后台 JobScheduler 是否应交给系统按 30min 指数退避重排：
     * 仅当本轮所有到期源全部失败（如离线/全体超时）时返回 true，避免成功源被无意义重复刷新；
     * 单源失败不影响他源，按源级 30min/6h 策略处理。
     */
    fun shouldRetryBackground(result: RecommendRefreshResult?): Boolean =
        result != null && !result.cleared &&
            result.succeededSources == 0 && result.failedSources > 0

    /**
     * 自动刷新是否到期：
     * - 上次失败：30min 内不重试；硬失败（http_4xx/not_feed/too_large/policy）24h 试一次；
     * - 成功 / 从未成功：last_fetched_at == null 或距上次成功 ≥ 6h。
     */
    fun isAutoDue(source: FeedSource, now: Long): Boolean {
        if (!source.enabled) return false
        val lastAttempt = source.lastAttemptAt
        val lastFetched = source.lastFetchedAt
        val failed = source.lastError != null &&
            (lastFetched == null || (lastAttempt ?: 0L) >= lastFetched)
        if (failed) {
            val kind = source.errorKind
            val minGap = if (isPermanentFailure(kind)) HARD_FAILURE_RETRY_MS else FAILURE_MIN_RETRY_MS
            val at = lastAttempt ?: 0L
            if (now - at < minGap) return false
        }
        return lastFetched == null || now - lastFetched >= AUTO_TTL_MS
    }

    /** 手动 force=true 无视 TTL 与失败间隔 */
    fun isDue(source: FeedSource, now: Long, force: Boolean = false): Boolean =
        force || isAutoDue(source, now)

    fun retryable(kind: String): Boolean = kind in RETRYABLE_KINDS

    /**
     * 单次运行内瞬态重试延迟：第 1 次 ≈2s、第 2 次 ≈6s（+确定性抖动）；
     * http_429 遵守 Retry-After（≤20s 等待，否则放弃本轮返回 null）。
     */
    fun retryDelayMs(attempt: Int, kind: String, retryAfterSeconds: Long? = null): Long? {
        if (!retryable(kind)) return null
        if (attempt !in 1..MAX_RETRIES) return null
        if (kind == "http_429" && retryAfterSeconds != null) {
            if (retryAfterSeconds > RETRY_AFTER_CAP_SECONDS) return null
            return (retryAfterSeconds.coerceAtLeast(0L)) * 1000L
        }
        val base = if (attempt == 1) 2_000L else 6_000L
        val jitter = (attempt.toLong() * 173L) % 400L
        return base + jitter
    }

    fun readableMessage(kind: String, httpCode: Int? = null, detail: String = ""): String = when (kind) {
        "offline" -> "无网络"
        "dns" -> "域名解析失败"
        "timeout" -> "请求超时（>25 秒）"
        "tls" -> "证书/TLS 握手失败"
        "http_429" -> "被限流（429），稍后自动重试"
        "http_5xx" -> "源站故障（HTTP ${httpCode ?: 503}）"
        "http_4xx" -> "源地址无效或被拒绝（HTTP ${httpCode ?: 404}）"
        "too_large" -> "响应过大已拒绝（>2 MB）"
        "not_feed" -> "返回的不是 RSS/Atom（可能被网关拦截）"
        "parse" -> "内容无法解析"
        "policy" -> "地址被安全策略拒绝"
        else -> detail.trim().ifBlank { "请求失败" }
    }

    /** 编码为 `<kind>|<中文可读短文案，≤120 字，已脱敏>` */
    fun encodeError(kind: String, detail: String = "", httpCode: Int? = null): String {
        val safeKind = sanitizeKind(kind)
        val fallback = readableMessage(safeKind, httpCode)
        val cleaned = sanitizeDetail(detail).ifBlank { fallback }
        return "$safeKind|${cleaned.ifBlank { fallback }}"
    }

    fun sanitizeKind(raw: String): String {
        val kind = raw.trim().lowercase()
        return if (ERROR_KINDS.contains(kind)) kind else "policy"
    }

    val ERROR_KINDS = setOf(
        "offline", "dns", "timeout", "tls", "http_429", "http_5xx", "http_4xx",
        "too_large", "not_feed", "parse", "policy",
    )

    /** 脱敏：严禁含 URL 查询串、api_key、mailto、API Key，≤120 字 */
    fun sanitizeDetail(raw: String): String {
        var s = raw
        s = s.replace(Regex("(?i)mailto:[^\\s&,;]+"), "")
        s = s.replace(Regex("(?i)(api[_-]?key|apikey|access[_-]?token|token|authorization|bearer)\\s*[=:]\\s*[^\\s,;]+"), "***")
        s = s.replace(Regex("(?i)https?://[^\\s\\u3000]+"), "[链接]")
        s = s.replace(Regex("(?i)[?&][a-z0-9_]+=[^&\\s]+"), "")
        s = s.replace(Regex("\\b(?:sk|pk|key|ghp)[-_][A-Za-z0-9_-]{8,}\\b"), "***")
        s = s.replace(Regex("\\s+"), " ").trim()
        return if (s.length <= MAX_ERROR_DETAIL_CHARS) s else s.take(MAX_ERROR_DETAIL_CHARS - 1) + "…"
    }

    fun errorTextOf(source: FeedSource): String? {
        val encoded = source.lastError ?: return null
        val kind = encoded.substringBefore('|')
        val detail = encoded.substringAfter('|', "")
        return detail.trim().ifBlank { readableMessage(kind) }
    }

    fun healthLabel(health: SourceHealth): String = when (health) {
        SourceHealth.NEVER -> "从未尝试"
        SourceHealth.OK -> "正常"
        SourceHealth.STALE_WARN -> "较旧"
        SourceHealth.STALE_EXPIRED -> "已过期"
        SourceHealth.ERROR -> "失败"
    }

    fun rhythmFor(source: FeedSource): String {
        val known = allKnownSources().firstOrNull { it.url.equals(source.url, ignoreCase = true) }
        if (known != null && known.rhythm.isNotBlank()) return known.rhythm
        return when (source.type.trim().lowercase()) {
            "arxiv" -> "约每 6 小时 / 工作日日更"
            "openalex" -> "约每 12 小时 / 每日索引"
            "crossref" -> "约每 6 小时 / 每日登记"
            "atom" -> "每日一次（工作日公告）"
            else -> "约每 3–6 小时 / 每日多更"
        }
    }

    fun noteFor(source: FeedSource): String {
        val known = allKnownSources().firstOrNull { it.url.equals(source.url, ignoreCase = true) }
        return known?.note.orEmpty()
    }

    /** 预置/目录内置源（不可删除）；仅用户自行添加的 RSS/Atom 源可删除 */
    fun isBuiltInSource(url: String): Boolean =
        allKnownSources().any { it.url.equals(url.trim(), ignoreCase = true) }

    fun isDeletableCustom(source: FeedSource): Boolean =
        source.isCustom && !isBuiltInSource(source.url)

    private fun allKnownSources(): List<DatabaseSchema.DefaultFeedSource> =
        DatabaseSchema.DEFAULT_FEED_SOURCES +
            DatabaseSchema.DEFAULT_ZH_FEED_SOURCES +
            DatabaseSchema.V8_SEED_FEED_SOURCES +
            DatabaseSchema.ZH_CATALOG_FEED_SOURCES +
            DatabaseSchema.EN_CATALOG_FEED_SOURCES

    fun publishLabel(type: String): String = when (type.trim().lowercase()) {
        "arxiv" -> "arXiv"
        "openalex" -> "OpenAlex"
        "crossref" -> "Crossref"
        "atom" -> "Atom"
        else -> "RSS"
    }

    /** arXiv 同 host 请求间隔 ≥3s：返回本次还需等待的毫秒数（0=无需等待） */
    fun arxivHostWaitMs(host: String, lastAt: Long, now: Long, minGapMs: Long = 3_000L): Long {
        if (!host.contains("arxiv.org", ignoreCase = true) || lastAt <= 0L) return 0L
        val wait = minGapMs - (now - lastAt)
        return if (wait > 0L) wait else 0L
    }
}
