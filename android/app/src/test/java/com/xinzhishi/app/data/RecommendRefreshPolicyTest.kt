package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.DriverManager
import java.time.Instant

class RecommendRefreshPolicyTest {
    private fun source(
        type: String = "rss",
        url: String = "https://example.org/feed",
        enabled: Boolean = true,
        lastFetchedAt: Long? = null,
        lastAttemptAt: Long? = null,
        lastError: String? = null,
    ) = FeedSource(
        id = 1, name = "源", type = type, url = url, enabled = enabled,
        lastFetchedAt = lastFetchedAt, createdAt = 1L,
        lastAttemptAt = lastAttemptAt, lastError = lastError,
    )

    private val hour = 3_600_000L
    private val now = 10_000 * hour

    @Test
    fun healthDerivationCoversNeverErrorAndStalenessThresholds() {
        assertEquals(SourceHealth.NEVER, RecommendRefreshPolicy.healthOf(source(), now))
        // 失败优先：lastError 非空且 lastAttemptAt >= lastFetchedAt
        assertEquals(
            SourceHealth.ERROR,
            RecommendRefreshPolicy.healthOf(
                source(lastFetchedAt = now - hour, lastAttemptAt = now - 1000L, lastError = "http_5xx|源站故障（HTTP 503）"),
                now,
            ),
        )
        assertEquals(
            SourceHealth.ERROR,
            RecommendRefreshPolicy.healthOf(
                source(lastFetchedAt = null, lastAttemptAt = now - 1000L, lastError = "offline|无网络"),
                now,
            ),
        )
        // 最近一次成功（lastFetchedAt > lastAttemptAt）按年龄判定
        assertEquals(
            SourceHealth.OK,
            RecommendRefreshPolicy.healthOf(
                source(lastFetchedAt = now - 2 * hour, lastAttemptAt = now - 3 * hour, lastError = "offline|无网络"),
                now,
            ),
        )
        assertEquals(SourceHealth.OK, RecommendRefreshPolicy.healthOf(source(lastFetchedAt = now - 23 * hour), now))
        assertEquals(SourceHealth.STALE_WARN, RecommendRefreshPolicy.healthOf(source(lastFetchedAt = now - 25 * hour), now))
        assertEquals(SourceHealth.STALE_EXPIRED, RecommendRefreshPolicy.healthOf(source(lastFetchedAt = now - 73 * hour), now))
        // 旧行仅有 last_fetched_at 也按年龄着色
        assertEquals(SourceHealth.OK, RecommendRefreshPolicy.healthOf(source(lastFetchedAt = now - 1 * hour), now))
        assertEquals(SourceHealth.STALE_EXPIRED, RecommendRefreshPolicy.healthOf(source(lastFetchedAt = now - 100 * hour), now))
    }

    @Test
    fun autoDueUsesUnified6hTtlAnd30minFailureRetryWithHardFailure24h() {
        // 禁用源永不自动刷新
        assertFalse(RecommendRefreshPolicy.isAutoDue(source(enabled = false), now))
        // 从未成功 → 到期
        assertTrue(RecommendRefreshPolicy.isAutoDue(source(), now))
        // 6h TTL 边界
        assertFalse(RecommendRefreshPolicy.isAutoDue(source(lastFetchedAt = now - 6 * hour + 1), now))
        assertTrue(RecommendRefreshPolicy.isAutoDue(source(lastFetchedAt = now - 6 * hour), now))
        assertTrue(RecommendRefreshPolicy.isAutoDue(source(lastFetchedAt = now - 7 * hour), now))
        // 失败后 30 分钟内不重试（即使上次成功已 >6h）
        val failed = source(
            lastFetchedAt = now - 9 * hour,
            lastAttemptAt = now - 29 * 60_000L,
            lastError = "timeout|请求超时（>25 秒）",
        )
        assertFalse(RecommendRefreshPolicy.isAutoDue(failed, now))
        assertTrue(RecommendRefreshPolicy.isAutoDue(failed.copy(lastAttemptAt = now - 30 * 60_000L), now))
        // 从未成功且失败后 30 分钟内也不重试
        val failedNever = source(lastAttemptAt = now - 10 * 60_000L, lastError = "offline|无网络")
        assertFalse(RecommendRefreshPolicy.isAutoDue(failedNever, now))
        assertTrue(RecommendRefreshPolicy.isAutoDue(failedNever.copy(lastAttemptAt = now - 31 * 60_000L), now))
        // 硬失败（http_4xx/not_feed/too_large/policy）24h 一次
        for (kind in listOf("http_4xx", "not_feed", "too_large", "policy")) {
            val hard = source(
                lastFetchedAt = now - 100 * hour,
                lastAttemptAt = now - 23 * hour,
                lastError = "$kind|失败",
            )
            assertFalse("$kind 23h should not retry", RecommendRefreshPolicy.isAutoDue(hard, now))
            assertTrue("$kind 24h should retry", RecommendRefreshPolicy.isAutoDue(hard.copy(lastAttemptAt = now - 24 * hour), now))
        }
        // 手动 force 无视 TTL 与失败间隔
        assertTrue(RecommendRefreshPolicy.isDue(failed, now, force = true))
        assertTrue(RecommendRefreshPolicy.isDue(source(enabled = false), now, force = true))
        assertFalse(RecommendRefreshPolicy.isDue(source(lastFetchedAt = now - hour), now, force = false))
    }

    @Test
    fun retryDelaysAnd429RetryAfterAreBounded() {
        assertEquals(2173L, RecommendRefreshPolicy.retryDelayMs(1, "timeout"))
        assertEquals(6346L, RecommendRefreshPolicy.retryDelayMs(2, "http_5xx"))
        assertTrue(RecommendRefreshPolicy.retryDelayMs(1, "offline") in 2000L..2399L)
        assertTrue(RecommendRefreshPolicy.retryDelayMs(2, "dns") in 6000L..6399L)
        assertTrue(RecommendRefreshPolicy.retryDelayMs(1, "parse") in 2000L..2399L)
        // 非瞬态错误不重试
        for (kind in listOf("http_4xx", "not_feed", "too_large", "policy", "tls")) {
            assertNull(kind, RecommendRefreshPolicy.retryDelayMs(1, kind))
            assertFalse(RecommendRefreshPolicy.retryable(kind))
        }
        assertTrue(RecommendRefreshPolicy.retryable("http_429"))
        assertEquals(5000L, RecommendRefreshPolicy.retryDelayMs(1, "http_429", retryAfterSeconds = 5))
        assertEquals(20000L, RecommendRefreshPolicy.retryDelayMs(1, "http_429", retryAfterSeconds = 20))
        assertNull(RecommendRefreshPolicy.retryDelayMs(1, "http_429", retryAfterSeconds = 21))
        assertNull(RecommendRefreshPolicy.retryDelayMs(3, "timeout"))
    }

    @Test
    fun errorEncodingSanitizesUrlQueryKeysMailtoAndLimitsLength() {
        val raw = "请求失败 https://api.example.org/works?filter=x&api_key=FAKE_SECRET_VALUE_123 " +
            "mailto:owner@example.com api_key=abc123 token=xyz sk-1234567890abcdef 详情"
        val clean = RecommendRefreshPolicy.sanitizeDetail(raw)
        assertFalse(clean.contains("http"))
        assertFalse(clean.contains("FAKE_SECRET_VALUE_123"))
        assertFalse(clean.contains("abc123"))
        assertFalse(clean.contains("api_key"))
        assertFalse(clean.contains("mailto"))
        assertFalse(clean.contains("owner@example.com"))
        assertFalse(clean.contains("sk-1234567890abcdef"))
        assertTrue(clean.length <= RecommendRefreshPolicy.MAX_ERROR_DETAIL_CHARS)

        val encoded = RecommendRefreshPolicy.encodeError("http_5xx", "源站故障（HTTP 503）", 503)
        assertEquals("http_5xx|源站故障（HTTP 503）", encoded)
        assertTrue(RecommendRefreshPolicy.encodeError("http_5xx", "").startsWith("http_5xx|源站故障（HTTP 503）"))
        assertTrue(RecommendRefreshPolicy.encodeError("http_4xx", "", 404).contains("HTTP 404"))
        val long = RecommendRefreshPolicy.encodeError("timeout", "超长".repeat(200))
        assertTrue(long.substringAfter('|').length <= 120)
        // 未知 kind 归一为 policy，不泄漏原始文本
        assertEquals("policy", RecommendRefreshPolicy.encodeError("weird_kind", "x").substringBefore('|'))
        // 所有枚举错误都有非空中文文案
        for (kind in RecommendRefreshPolicy.ERROR_KINDS) {
            val msg = RecommendRefreshPolicy.readableMessage(kind, 500)
            assertTrue("empty message for $kind", msg.isNotBlank())
            assertTrue("message should be Chinese: $msg", msg.any { it in '\u4e00'..'\u9fff' })
        }
        val s = source(lastAttemptAt = 1L, lastError = "http_429|被限流（429），稍后自动重试")
        assertEquals("被限流（429），稍后自动重试", RecommendRefreshPolicy.errorTextOf(s))
        assertEquals("http_429", s.errorKind)
        assertEquals("被限流（429），稍后自动重试", s.errorMessage)
        assertNull(RecommendRefreshPolicy.errorTextOf(source()))
    }

    @Test
    fun healthLabelsRhythmsAndNotesAreChineseAndSourceSpecific() {
        for (h in SourceHealth.entries) {
            val label = RecommendRefreshPolicy.healthLabel(h)
            assertTrue(label.isNotBlank())
            assertTrue(label.any { it in '\u4e00'..'\u9fff' })
        }
        val arxiv = source(type = "arxiv", url = "https://export.arxiv.org/api/query")
        assertTrue(RecommendRefreshPolicy.rhythmFor(arxiv).contains("6 小时"))
        val chem = source(type = "atom", url = "https://rss.arxiv.org/atom/physics.chem-ph+cond-mat.mtrl-sci")
        assertTrue(RecommendRefreshPolicy.rhythmFor(chem).contains("每日一次"))
        val qbit = source(type = "rss", url = "https://www.qbitai.com/feed")
        assertTrue(RecommendRefreshPolicy.rhythmFor(qbit).contains("3 小时"))
        val sciencenet = source(type = "rss", url = "https://www.sciencenet.cn/xml/news-0.aspx?news=0")
        assertTrue(RecommendRefreshPolicy.noteFor(sciencenet).contains("HTTP"))
        val crossref = source(type = "crossref", url = "https://api.crossref.org/works")
        assertTrue(RecommendRefreshPolicy.noteFor(crossref).contains("实验性"))
        val custom = source(type = "rss", url = "https://my.example.org/feed")
        assertTrue(RecommendRefreshPolicy.rhythmFor(custom).contains("3–6 小时"))
        assertTrue(RecommendRefreshPolicy.noteFor(custom).isEmpty())
    }

    @Test
    fun policyConstantsAndArxivHostGateMatchSpec() {
        assertEquals(6 * hour, RecommendRefreshPolicy.AUTO_TTL_MS)
        assertEquals(30 * 60_000L, RecommendRefreshPolicy.FAILURE_MIN_RETRY_MS)
        assertEquals(24 * hour, RecommendRefreshPolicy.HARD_FAILURE_RETRY_MS)
        assertEquals(24 * hour, RecommendRefreshPolicy.STALE_WARN_MS)
        assertEquals(72 * hour, RecommendRefreshPolicy.STALE_EXPIRED_MS)
        assertEquals(30 * 60_000L, RecommendRefreshPolicy.FOREGROUND_DEBOUNCE_MS)
        assertEquals(10 * 60_000L, RecommendRefreshPolicy.AUTO_MIN_INTERVAL_MS)
        assertEquals(6 * hour, RecommendRefreshPolicy.PERIODIC_INTERVAL_MS)
        assertEquals(25_000L, RecommendRefreshPolicy.PER_SOURCE_TIMEOUT_MS)
        assertEquals(8L, RecommendRefreshPolicy.CONNECT_TIMEOUT_SEC)
        assertEquals(15L, RecommendRefreshPolicy.READ_TIMEOUT_SEC)
        assertEquals(25L, RecommendRefreshPolicy.CALL_TIMEOUT_SEC)

        assertEquals(0L, RecommendRefreshPolicy.arxivHostWaitMs("export.arxiv.org", 0L, 1000L))
        assertEquals(2000L, RecommendRefreshPolicy.arxivHostWaitMs("export.arxiv.org", 1000L, 2000L))
        assertEquals(0L, RecommendRefreshPolicy.arxivHostWaitMs("export.arxiv.org", 1000L, 5000L))
        assertEquals(0L, RecommendRefreshPolicy.arxivHostWaitMs("example.org", 1000L, 2000L))
        // 数据模型派生属性
        val experimental = source(type = "crossref")
        assertTrue(experimental.isExperimental)
        assertFalse(source(type = "rss").isExperimental)
        assertEquals("Crossref", RecommendRefreshPolicy.publishLabel("crossref"))
        assertNotNull(RecommendRefreshPolicy.encodeError("offline", ""))
    }

    @Test
    fun builtInSourcesAreNotDeletableWhileCustomRssIs() {
        assertTrue(RecommendRefreshPolicy.isBuiltInSource("https://export.arxiv.org/api/query"))
        assertTrue(RecommendRefreshPolicy.isBuiltInSource("https://www.qbitai.com/feed"))
        assertTrue(RecommendRefreshPolicy.isBuiltInSource("https://rss.arxiv.org/atom/physics.chem-ph+cond-mat.mtrl-sci"))
        assertTrue(RecommendRefreshPolicy.isBuiltInSource("https://www.sciencenet.cn/xml/news-0.aspx?news=0"))
        assertTrue(RecommendRefreshPolicy.isBuiltInSource("https://phys.org/rss-feed/chemistry-news/"))
        assertFalse(RecommendRefreshPolicy.isBuiltInSource("https://example.org/user-custom-feed.xml"))
        assertFalse(RecommendRefreshPolicy.isDeletableCustom(source(url = "https://www.qbitai.com/feed")))
        assertFalse(RecommendRefreshPolicy.isDeletableCustom(source(type = "arxiv", url = "https://export.arxiv.org/api/query")))
        assertTrue(RecommendRefreshPolicy.isDeletableCustom(source(type = "rss", url = "https://example.org/user-custom-feed.xml")))
    }

    @Test
    fun futureDirtyDatesAreClampedOrFallbackForDisplay() {
        val fixedNow = Instant.parse("2026-12-29T16:00:00Z").toEpochMilli() // 2026-12-30 00:00 CST
        val created = Instant.parse("2026-12-20T11:55:00Z").toEpochMilli()
        val future2027 = Instant.parse("2027-06-04T00:00:00Z").toEpochMilli()
        // 旧脏数据 published_at=2027-06-04, created_at=2026-12-20 → 显示回退到 created_at，不出现未来日期
        val effective = RecommendRefreshPolicy.effectiveDisplayTime(future2027, created, fixedNow)
        assertEquals(created, effective)
        assertTrue(effective!! <= fixedNow)
        // published_at 在 now 之后（哪怕只晚几小时）也回退到 created_at
        val slightlyFuture = fixedNow + 3 * 3_600_000L
        assertEquals(created, RecommendRefreshPolicy.effectiveDisplayTime(slightlyFuture, created, fixedNow))
        // 正常数据取 min(published_at, created_at)
        val published = fixedNow - 2 * 86_400_000L
        // 正常数据取 min(published_at, created_at)：created_at 更早时以 created_at 为准
        assertEquals(created, RecommendRefreshPolicy.effectiveDisplayTime(published, created, fixedNow))
        assertEquals(published, RecommendRefreshPolicy.effectiveDisplayTime(published, published + 1000L, fixedNow))
        assertEquals(published, RecommendRefreshPolicy.effectiveDisplayTime(published, fixedNow, fixedNow))
        // 无 published_at 回退 created_at；两者都非法则 null（UI 显示 —）；都未来则钳制为 now（≤今天）
        assertEquals(created, RecommendRefreshPolicy.effectiveDisplayTime(null, created, fixedNow))
        assertNull(RecommendRefreshPolicy.effectiveDisplayTime(null, 0L, fixedNow))
        assertEquals(fixedNow, RecommendRefreshPolicy.effectiveDisplayTime(future2027, future2027, fixedNow))
        // 通用时间戳展示钳制 ≤ now
        assertEquals(fixedNow, RecommendRefreshPolicy.clampDisplayTimestamp(future2027, fixedNow))
        assertEquals(created, RecommendRefreshPolicy.clampDisplayTimestamp(created, fixedNow))
        assertNull(RecommendRefreshPolicy.clampDisplayTimestamp(null, fixedNow))
        assertNull(RecommendRefreshPolicy.clampDisplayTimestamp(0L, fixedNow))
    }

    @Test
    fun latestItemSqlIgnoresFutureDirtyRowsAndFallsBackToCreatedAt() {
        val fixedNow = Instant.parse("2026-12-29T16:00:00Z").toEpochMilli()
        val created = Instant.parse("2026-12-20T11:55:00Z").toEpochMilli()
        val future2027 = Instant.parse("2027-06-04T00:00:00Z").toEpochMilli()
        val validNew = Instant.parse("2026-12-28T10:00:00Z").toEpochMilli()
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { st ->
                st.execute("CREATE TABLE recommendations (id INTEGER PRIMARY KEY, source_id INTEGER, published_at INTEGER, created_at INTEGER)")
                st.execute(
                    "INSERT INTO recommendations VALUES " +
                        "(1, 2, $future2027, $created)," +   // 旧 OpenAlex 未来脏日期 2027-06-04
                        "(2, 2, $validNew, $fixedNow)," +    // 同源合法新条目（created_at 晚于 published_at）
                        "(3, 5, NULL, $created)," +          // 无 published_at 回退 created_at
                        "(4, 6, ${future2027 + 10_000L}, ${future2027 + 20_000L})," + // 两者都未来 → 不展示
                        "(5, 7, ${fixedNow + 3 * 3_600_000L}, $created)", // 仅略晚于 now → 回退 created_at
                )
            }
            val map = HashMap<Long, Long>()
            db.prepareStatement(RecommendRefreshPolicy.LATEST_ITEM_SQL).use { ps ->
                ps.setLong(1, fixedNow)
                ps.setLong(2, fixedNow)
                ps.setLong(3, fixedNow)
                ps.executeQuery().use { rs ->
                    while (rs.next()) {
                        val v = rs.getLong(2)
                        if (!rs.wasNull()) map[rs.getLong(1)] = v
                    }
                }
            }
            // OpenAlex 源最近条目 = 合法新条目 2026-12-28，绝不是 2027-06-04
            assertEquals(validNew, map[2])
            assertTrue(map.values.all { it <= fixedNow })
            // 无 published_at 的源回退 created_at
            assertEquals(created, map[5])
            // 全部为未来脏日期的源钳制为 now（≤今天，不出现未来日期）
            assertEquals(fixedNow, map[6])
            // 略晚于 now 的未来日期回退 created_at
            assertEquals(created, map[7])
        }
    }

    @Test
    fun backgroundRetryOnlyWhenAllDueSourcesFail() {
        fun result(ok: Int, failed: Int, cleared: Boolean = false) = RecommendRefreshResult(
            added = 0, fetched = 0, succeededSources = ok, failedSources = failed,
            errors = emptyList(), perSource = emptyList(), cleared = cleared,
        )
        assertTrue(RecommendRefreshPolicy.shouldRetryBackground(result(0, 3)))
        assertFalse(RecommendRefreshPolicy.shouldRetryBackground(result(2, 1)))
        assertFalse(RecommendRefreshPolicy.shouldRetryBackground(result(1, 0)))
        assertFalse(RecommendRefreshPolicy.shouldRetryBackground(result(0, 0)))
        assertFalse(RecommendRefreshPolicy.shouldRetryBackground(result(0, 3, cleared = true)))
        assertFalse(RecommendRefreshPolicy.shouldRetryBackground(null))
    }
}
