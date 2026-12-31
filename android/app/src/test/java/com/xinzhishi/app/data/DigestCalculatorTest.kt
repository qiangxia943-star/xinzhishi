package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class DigestCalculatorTest {
    private val zone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun ts(y: Int, m: Int, d: Int, hour: Int = 10): Long {
        val cal = Calendar.getInstance(zone, Locale.CHINA)
        cal.clear()
        cal.set(y, m - 1, d, hour, 0, 0)
        return cal.timeInMillis
    }

    private fun article(
        id: Long,
        createdAt: Long,
        isRead: Boolean = false,
        isStarred: Boolean = false,
        tags: List<String> = emptyList(),
        title: String = "文章$id",
    ) = Article(
        id = id,
        url = "https://mp.weixin.qq.com/s/d-$id",
        title = title,
        account = "测试号",
        publishTime = createdAt,
        coverPath = null,
        summary = "摘要",
        tags = tags,
        folderId = 1L,
        createdAt = createdAt,
        isRead = isRead,
        isStarred = isStarred,
    )

    private val now = ts(2026, 12, 19, 10)
    private val articles = listOf(
        article(1, ts(2026, 12, 19), true, true, listOf("锂硫电池", "正极")),
        article(2, ts(2026, 12, 18), true, false, listOf("锂硫电池", "MnO2")),
        article(3, ts(2026, 12, 16), false, true, listOf("MnO2", "表征")),
        article(4, ts(2026, 12, 14, 0), false, false, listOf("锂硫电池")),
        article(5, ts(2026, 12, 13, 23), false, false, listOf("上周")),
        article(6, ts(2026, 12, 5), true, false, listOf("锂硫电池", "正极")),
        article(7, ts(2026, 11, 30, 23), false, true, listOf("十一月")),
    )

    @Test
    fun weeklyWindowIsMondayToSundayInShanghaiTimezone() {
        val (start, end) = DigestCalculator.weekWindow(now, zone)
        assertEquals(ts(2026, 12, 14, 0), start)
        assertEquals(ts(2026, 12, 21, 0), end)
    }

    @Test
    fun monthlyWindowIsFirstDayToNextMonth() {
        val (start, end) = DigestCalculator.monthWindow(now, zone)
        assertEquals(ts(2026, 12, 1, 0), start)
        assertEquals(ts(2027, 1, 1, 0), end)
    }

    @Test
    fun weeklyDigestCountsReadsStarsHotTagsAndHighlights() {
        val d = DigestCalculator.compute(articles, DigestType.WEEKLY, now, zone)
        assertEquals(DigestType.WEEKLY, d.type)
        assertEquals(2026, d.year)
        assertEquals(51, d.weekOfYear)
        assertEquals(0, d.month)
        assertEquals(4, d.totalCount)
        assertEquals(2, d.readCount)
        assertEquals(2, d.starredCount)
        assertEquals("第 51 周（12.14–12.20）", d.label)
        assertEquals("12.14–12.20", d.rangeLabel)
        // 热门标签：锂硫电池 3、正极 1、MnO2 2、表征 1 → 按次数降序、同次数按名称
        assertEquals("锂硫电池", d.hotTags[0].tag)
        assertEquals(3, d.hotTags[0].count)
        assertEquals("MnO2", d.hotTags[1].tag)
        assertEquals(2, d.hotTags[1].count)
        assertEquals(7, d.hotTags.sumOf { it.count })
        // 精选：星标优先，再按时间倒序
        assertEquals(listOf(1L, 3L, 2L), d.highlights.map { it.id })
        assertTrue(d.localSummary.contains("本周收藏 4 篇"))
        assertTrue(d.localSummary.contains("已读 2 篇"))
        assertTrue(d.localSummary.contains("星标 2 篇"))
        assertTrue(d.localSummary.contains("锂硫电池"))
    }

    @Test
    fun monthlyDigestCoversWholeMonthAndExcludesOtherMonths() {
        val d = DigestCalculator.compute(articles, DigestType.MONTHLY, now, zone)
        assertEquals(DigestType.MONTHLY, d.type)
        assertEquals(2026, d.year)
        assertEquals(12, d.month)
        assertEquals(0, d.weekOfYear)
        assertEquals(6, d.totalCount) // id 1-6 计入本月，id 7 (11-30) 不计入
        assertEquals(3, d.readCount)
        assertEquals(2, d.starredCount)
        assertEquals("2026年12月", d.label)
        assertEquals(listOf(1L, 3L, 2L), d.highlights.map { it.id })
        assertTrue(d.localSummary.contains("本月收藏 6 篇"))
        assertEquals("锂硫电池", d.hotTags[0].tag)
        assertEquals(4, d.hotTags[0].count)
    }

    @Test
    fun emptyPeriodProducesZeroDigestWithFriendlySummary() {
        val d = DigestCalculator.compute(emptyList(), DigestType.WEEKLY, now, zone)
        assertEquals(0, d.totalCount)
        assertEquals(0, d.readCount)
        assertEquals(0, d.starredCount)
        assertTrue(d.hotTags.isEmpty())
        assertTrue(d.highlights.isEmpty())
        assertTrue(d.localSummary.contains("还没有新的收藏"))
    }

    @Test
    fun hotTagsJsonRoundTrip() {
        val tags = listOf(HotTag("锂硫电池", 4), HotTag("含\"引号\"", 2))
        val json = DigestCalculator.encodeHotTags(tags)
        assertEquals(tags, DigestCalculator.decodeHotTags(json))
        assertTrue(DigestCalculator.decodeHotTags("bad").isEmpty())
        assertTrue(DigestCalculator.decodeHotTags(null).isEmpty())
    }

    @Test
    fun digestRecordCacheKeyUsesZeroForUnusedDimension() {
        val weekly = DigestCalculator.compute(articles, DigestType.WEEKLY, now, zone)
        assertEquals(51, weekly.weekKey)
        assertEquals(0, weekly.monthKey)
        val monthly = DigestCalculator.compute(articles, DigestType.MONTHLY, now, zone)
        assertEquals(0, monthly.weekKey)
        assertEquals(12, monthly.monthKey)
        val record = DigestRecord(
            summaryType = monthly.type.key,
            year = monthly.year,
            weekOfYear = monthly.weekKey,
            month = monthly.monthKey,
            articleCount = monthly.totalCount,
            readCount = monthly.readCount,
            starredCount = monthly.starredCount,
            hotTagsJson = DigestCalculator.encodeHotTags(monthly.hotTags),
            generatedSummary = "AI 总结正文",
            generatedAt = now,
        )
        assertNotNull(record)
        assertEquals("monthly", record.summaryType)
        assertEquals(12, record.month)
    }

    @Test
    fun contentFingerprintChangesWhenArticleSetOrStateChangesAndInvalidatesRecord() {
        val digest = DigestCalculator.compute(articles, DigestType.WEEKLY, now, zone)
        val fp = digest.contentFingerprint
        assertTrue(UpdatePolicy.isValidSha256(fp))
        // 同一文章集合重复计算指纹稳定（与传入顺序无关）
        val shuffled = DigestCalculator.compute(articles.reversed(), DigestType.WEEKLY, now, zone)
        assertEquals(fp, shuffled.contentFingerprint)

        val record = DigestRecord(
            summaryType = digest.type.key,
            year = digest.year,
            weekOfYear = digest.weekKey,
            month = digest.monthKey,
            articleCount = digest.totalCount,
            readCount = digest.readCount,
            starredCount = digest.starredCount,
            hotTagsJson = DigestCalculator.encodeHotTags(digest.hotTags),
            generatedSummary = "AI 总结",
            generatedAt = now,
            contentFingerprint = fp,
        )
        assertTrue(DigestCalculator.isRecordValid(record, digest))
        // 旧版本/空指纹记录视为失效
        assertFalse(DigestCalculator.isRecordValid(record.copy(contentFingerprint = ""), digest))
        assertFalse(DigestCalculator.isRecordValid(null, digest))

        // 已读状态变化 → 指纹变化 → 旧 AI 总结失效
        val readChanged = articles.map { if (it.id == 1L) it.copy(isRead = false) else it }
        val digestRead = DigestCalculator.compute(readChanged, DigestType.WEEKLY, now, zone)
        assertTrue(fp != digestRead.contentFingerprint)
        assertFalse(DigestCalculator.isRecordValid(record, digestRead))

        // 标签变化 → 指纹变化
        val tagChanged = articles.map { if (it.id == 1L) it.copy(tags = it.tags + "新标签") else it }
        val digestTag = DigestCalculator.compute(tagChanged, DigestType.WEEKLY, now, zone)
        assertTrue(fp != digestTag.contentFingerprint)
        assertFalse(DigestCalculator.isRecordValid(record, digestTag))

        // 周期内新增文章 → 指纹变化
        val added = articles + article(99, ts(2026, 12, 17), false, false, listOf("新增"))
        val digestAdded = DigestCalculator.compute(added, DigestType.WEEKLY, now, zone)
        assertTrue(fp != digestAdded.contentFingerprint)
        assertFalse(DigestCalculator.isRecordValid(record, digestAdded))
    }
}
