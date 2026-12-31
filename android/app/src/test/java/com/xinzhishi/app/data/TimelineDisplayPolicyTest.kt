package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class TimelineDisplayPolicyTest {
    private val zone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun ts(y: Int, m: Int, d: Int, hour: Int = 9): Long {
        val cal = Calendar.getInstance(zone, Locale.CHINA)
        cal.clear()
        cal.set(y, m - 1, d, hour, 0, 0)
        return cal.timeInMillis
    }

    private fun article(id: Long, createdAt: Long) = Article(
        id = id,
        url = "https://mp.weixin.qq.com/s/t-$id",
        title = "A$id",
        account = "测试号",
        publishTime = createdAt,
        coverPath = null,
        summary = "",
        tags = emptyList(),
        folderId = 1L,
        createdAt = createdAt,
    )

    @Test
    fun topCountMatchesFilteredGroupSumAcrossYearsAndRanges() {
        val now = ts(2026, 12, 29)
        val articles = listOf(
            article(1, ts(2026, 12, 29)),
            article(2, ts(2026, 12, 21)),
            article(3, ts(2026, 12, 2)),
            article(4, ts(2026, 11, 30)),
            article(5, ts(2025, 8, 15)),
            article(6, ts(2025, 7, 1)),
        )
        val allYears = TimelineBuilder.groupByRange(articles, TimelineRange.ALL, now, zone)
        assertEquals(articles.size, TimelineDisplayPolicy.totalCount(allYears))
        assertEquals(6, TimelineDisplayPolicy.totalCount(allYears))
        // 按月计数求和与顶栏总数口径一致，不再出现「顶栏 26 / 年份 22」的视觉歧义
        assertEquals(
            TimelineDisplayPolicy.totalCount(allYears),
            allYears.sumOf { y -> y.months.sumOf { it.count } },
        )
        val todayCount = TimelineDisplayPolicy.totalCount(
            TimelineBuilder.groupByRange(articles, TimelineRange.TODAY, now, zone),
        )
        assertEquals(1, todayCount)
        val monthCount = TimelineDisplayPolicy.totalCount(
            TimelineBuilder.groupByRange(articles, TimelineRange.MONTH, now, zone),
        )
        assertEquals(3, monthCount)
    }

    @Test
    fun mergedMonthHeaderAndDayHeaderLabelsAreCompactAndConsistent() {
        assertEquals("2026年12月 · 16 篇", TimelineDisplayPolicy.monthHeaderLabel(2026, 12, 16))
        assertEquals("2025年8月 · 1 篇", TimelineDisplayPolicy.monthHeaderLabel(2025, 8, 1))
        assertEquals("12月29日 周二 · 2 篇", TimelineDisplayPolicy.dayHeaderLabel(12, 29, "周二", 2))
        assertEquals("12月29日 · 1 篇", TimelineDisplayPolicy.dayHeaderLabel(12, 29, "", 1))
        assertEquals("2026年12月 · 16 篇", TimelineDisplayPolicy.monthIndexLabel(2026, 12, 16))
    }
}
