package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class TimelineBuilderTest {
    private val zone: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    private fun ts(y: Int, m: Int, d: Int, hour: Int = 9, min: Int = 0): Long {
        val cal = Calendar.getInstance(zone, Locale.CHINA)
        cal.clear()
        cal.set(y, m - 1, d, hour, min, 0)
        return cal.timeInMillis
    }

    private fun article(
        id: Long,
        title: String,
        publishTime: Long?,
        createdAt: Long = publishTime ?: 0L,
        isRead: Boolean = false,
        isStarred: Boolean = false,
        tags: List<String> = emptyList(),
    ) = Article(
        id = id,
        url = "https://mp.weixin.qq.com/s/t-$id",
        title = title,
        account = "测试号",
        publishTime = publishTime,
        coverPath = null,
        summary = "摘要$id",
        tags = tags,
        folderId = 1L,
        createdAt = createdAt,
        isRead = isRead,
        isStarred = isStarred,
    )

    private fun tenArticles(): List<Article> = listOf(
        article(1, "A1", ts(2026, 12, 19, 10)),
        article(2, "A2", ts(2026, 12, 19, 8)),
        article(3, "A3", ts(2026, 12, 18, 20)),
        article(4, "A4", ts(2026, 12, 10, 12)),
        article(5, "A5", ts(2026, 12, 1, 9)),
        article(6, "A6", ts(2026, 11, 30, 9)),
        article(7, "A7", ts(2026, 11, 5, 9)),
        article(8, "A8", ts(2026, 10, 1, 9)),
        article(9, "A9", ts(2025, 12, 31, 23)),
        article(10, "A10", ts(2025, 1, 1, 0)),
    )

    @Test
    fun groupsTenArticlesIntoYearMonthDayWithCountsAndOrder() {
        val years = TimelineBuilder.group(tenArticles(), zone)
        assertEquals(listOf(2026, 2025), years.map { it.year })
        assertEquals(listOf(8, 2), years.map { it.count })

        val y2026 = years[0]
        assertEquals(listOf(12, 11, 10), y2026.months.map { it.month })
        assertEquals(listOf(5, 2, 1), y2026.months.map { it.count })

        val dec = y2026.months[0]
        assertEquals(listOf(19, 18, 10, 1), dec.days.map { it.day })
        assertEquals(listOf(2, 1, 1, 1), dec.days.map { it.count })
        // 同一天按时间倒序
        assertEquals(listOf("A1", "A2"), dec.days[0].articles.map { it.title })
        assertEquals("周六", dec.days[0].weekdayLabel)
        assertEquals("周五", dec.days[1].weekdayLabel)

        val y2025 = years[1]
        assertEquals(listOf(12, 1), y2025.months.map { it.month })
        assertEquals(listOf(1, 1), y2025.months.map { it.count })
    }

    @Test
    fun importTodayWinsOverPublicationAndBreaksTiesById() {
        val now = ts(2026, 12, 19)
        val old = ts(2019, 1, 1)
        val items = listOf(article(1, "新", null, now), article(2, "旧", old, now), article(3, "旧库", old, 0))
        val today = TimelineBuilder.filterByRange(items, TimelineRange.TODAY, now)
        assertEquals(listOf(2L, 1L), today.map { it.id })
        assertEquals(old, TimelineBuilder.articleTimestamp(items.last()))
        assertEquals(0L, TimelineBuilder.articleTimestamp(article(4, "未知", null, -1)))
        val day = TimelineBuilder.groupByRange(items, TimelineRange.TODAY, now).single().months.single().days.single()
        assertEquals(19, day.day)
        assertEquals(today, day.articles)
    }

    @Test
    fun rowsKeepDayBoundariesForEvenAndOddCounts() {
        val years = TimelineBuilder.group((1L..5L).map { article(it, "文章", ts(2026, 12, if (it > 2) 19 else 18)) })
        val list = TimelineBuilder.buildRows(years, TimelineViewMode.LIST)
        assertEquals(TimelineRow.YearHeader(2026, 5), list[0])
        assertEquals(TimelineRow.MonthHeader(2026, 12, 5), list[1])
        assertTrue(list[2] is TimelineRow.DayHeader)
        assertEquals(listOf(5L, 4L, 3L, 2L, 1L), list.filterIsInstance<TimelineRow.ArticleRow>().map { it.article.id })
        val album = TimelineBuilder.buildRows(years, TimelineViewMode.ALBUM).filterIsInstance<TimelineRow.AlbumRow>()
        assertEquals(listOf(2, 1, 2), album.map { it.items.size })
        assertEquals(listOf(0, 1, 0), album.map { it.rowIndex })
        assertEquals(listOf("2026-12-19", "2026-12-19", "2026-12-18"), album.map { it.dayKey })
    }

    @Test
    fun rangeFiltersTodayWeekMonthAll() {
        val now = ts(2026, 12, 19, 12)
        val articles = tenArticles()
        assertEquals(listOf("A1", "A2"), TimelineBuilder.filterByRange(articles, TimelineRange.TODAY, now, zone).map { it.title })
        // 2026-12-14（周一）至 2026-12-20（周日）
        assertEquals(
            listOf("A1", "A2", "A3"),
            TimelineBuilder.filterByRange(articles, TimelineRange.WEEK, now, zone).map { it.title },
        )
        assertEquals(
            listOf("A1", "A2", "A3", "A4", "A5"),
            TimelineBuilder.filterByRange(articles, TimelineRange.MONTH, now, zone).map { it.title },
        )
        assertEquals(10, TimelineBuilder.filterByRange(articles, TimelineRange.ALL, now, zone).size)

        // 本周筛选 + 分组
        val weekYears = TimelineBuilder.groupByRange(articles, TimelineRange.WEEK, now, zone)
        assertEquals(1, weekYears.size)
        assertEquals(1, weekYears[0].months.size)
        assertEquals(listOf(19, 18), weekYears[0].months[0].days.map { it.day })
        assertEquals(3, weekYears[0].months[0].count)
    }

    @Test
    fun weekBoundariesRespectMondayStart() {
        // 2026-12-14 00:00 是周一；2026-12-13 23:59 属于上一周
        assertTrue(TimelineBuilder.filterByRange(
            listOf(article(1, "周一零点", ts(2026, 12, 14, 0))),
            TimelineRange.WEEK,
            ts(2026, 12, 19, 12),
            zone,
        ).size == 1)
        assertTrue(TimelineBuilder.filterByRange(
            listOf(article(2, "上周日", ts(2026, 12, 13, 23, 59))),
            TimelineRange.WEEK,
            ts(2026, 12, 19, 12),
            zone,
        ).isEmpty())
    }

    @Test
    fun emptyInputReturnsEmptyGroups() {
        assertTrue(TimelineBuilder.group(emptyList(), zone).isEmpty())
        assertTrue(TimelineBuilder.groupByRange(emptyList(), TimelineRange.ALL, ts(2026, 12, 19), zone).isEmpty())
    }

    @Test
    fun hundredArticlesGroupUnderFiftyMilliseconds() {
        val base = ts(2025, 1, 1, 0)
        val articles = (1..100).map { i ->
            article(
                id = i.toLong(),
                title = "文章$i",
                publishTime = base + i * 3L * 24 * 60 * 60 * 1000,
                tags = listOf("标签${i % 7}"),
            )
        }
        // 预热
        TimelineBuilder.group(articles.take(10), zone)
        val start = System.nanoTime()
        val years = TimelineBuilder.group(articles, zone)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000.0
        assertEquals(100, years.sumOf { it.count })
        println("TimelineBuilder 100 articles grouping: %.3f ms".format(elapsedMs))
        assertTrue("grouping 100 articles took ${elapsedMs}ms", elapsedMs < 50.0)
    }

    @Test
    fun monthIndexHighlightFollowsJumpedYearHeaderWithoutOffByOne() {
        val months = listOf(
            TimelineMonthIndexInfo("2026-12", 2026, 12, 1),
            TimelineMonthIndexInfo("2026-11", 2026, 11, 13),
            TimelineMonthIndexInfo("2026-10", 2026, 10, 20),
            TimelineMonthIndexInfo("2026-9", 2026, 9, 25),
            TimelineMonthIndexInfo("2025-8", 2025, 8, 29),
            TimelineMonthIndexInfo("2025-6", 2025, 6, 32),
        )
        // 跳到 25/8 时若首个可见项是 2025 年标题（index 28），必须高亮 2025-8 而非 2026-9
        assertEquals(
            "2025-8",
            TimelineIndexPolicy.activeMonthKey(
                firstVisibleItemIndex = 28,
                firstVisibleYearHeader = 2025,
                months = months,
            ),
        )
        // 正常位于月份内 day/article：归属所在月份
        assertEquals("2025-8", TimelineIndexPolicy.activeMonthKey(31, null, months))
        assertEquals("2025-6", TimelineIndexPolicy.activeMonthKey(33, null, months))
        assertEquals("2026-12", TimelineIndexPolicy.activeMonthKey(3, null, months))
        // 月份 header 自身为首个可见项
        assertEquals("2026-11", TimelineIndexPolicy.activeMonthKey(13, null, months))
        // 顶部 YearHeader 2026 归属首个月份
        assertEquals("2026-12", TimelineIndexPolicy.activeMonthKey(0, 2026, months))
        // 空索引安全
        assertEquals(null, TimelineIndexPolicy.activeMonthKey(0, 2026, emptyList()))
    }
}
