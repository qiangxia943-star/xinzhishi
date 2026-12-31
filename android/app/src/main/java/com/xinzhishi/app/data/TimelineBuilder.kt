package com.xinzhishi.app.data

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** 时间线顶部快速筛选 */
enum class TimelineRange(val label: String) {
    TODAY("今日"),
    WEEK("本周"),
    MONTH("本月"),
    ALL("全部"),
}

data class DayGroup(
    val day: Int,
    val weekdayLabel: String,
    val articles: List<Article>,
    val count: Int = articles.size,
)

data class MonthGroup(
    val year: Int,
    val month: Int,
    val count: Int,
    val days: List<DayGroup>,
)

data class YearGroup(
    val year: Int,
    val count: Int,
    val months: List<MonthGroup>,
)

/**
 * 相册式时间线分组（纯 Kotlin，JVM 单测直接运行）：
 * - 文章时间优先取 createdAt，缺失时回退 publishTime；
 * - 按 年 → 月 → 日 降序分组；
 * - 支持 今日 / 本周 / 本月 / 全部 筛选（时区 Asia/Shanghai）。
 */
object TimelineBuilder {
    val DEFAULT_ZONE: TimeZone get() = TimeZone.getTimeZone("Asia/Shanghai")
    private val WEEKDAYS = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")

    fun articleTimestamp(article: Article): Long =
        if (article.createdAt > 0L) article.createdAt else article.publishTime ?: 0L

    private val importOrder = compareByDescending<Article> { articleTimestamp(it) }.thenByDescending { it.id }

    fun filterByRange(
        articles: List<Article>,
        range: TimelineRange,
        now: Long,
        zone: TimeZone = DEFAULT_ZONE,
    ): List<Article> {
        if (range == TimelineRange.ALL) return articles.sortedWith(importOrder)
        val (start, end) = when (range) {
            TimelineRange.TODAY -> dayWindow(now, zone)
            TimelineRange.WEEK -> DigestCalculator.weekWindow(now, zone)
            TimelineRange.MONTH -> DigestCalculator.monthWindow(now, zone)
            TimelineRange.ALL -> Long.MIN_VALUE to Long.MAX_VALUE
        }
        return articles.filter { articleTimestamp(it) in start until end }.sortedWith(importOrder)
    }

    fun group(
        articles: List<Article>,
        zone: TimeZone = DEFAULT_ZONE,
    ): List<YearGroup> = groupSorted(articles.sortedWith(importOrder), zone)

    private fun groupSorted(sorted: List<Article>, zone: TimeZone): List<YearGroup> {
        if (sorted.isEmpty()) return emptyList()
        val cal = Calendar.getInstance(zone, Locale.CHINA)

        // 保持插入顺序（已按时间倒序），LinkedHashMap 保证年/月/日顺序稳定
        val byYear = LinkedHashMap<Int, LinkedHashMap<Int, LinkedHashMap<Int, MutableList<Article>>>>()
        val dayWeekday = HashMap<Int, String>()
        for (a in sorted) {
            cal.timeInMillis = articleTimestamp(a)
            val y = cal.get(Calendar.YEAR)
            val m = cal.get(Calendar.MONTH) + 1
            val d = cal.get(Calendar.DAY_OF_MONTH)
            val wd = WEEKDAYS[(cal.get(Calendar.DAY_OF_WEEK) - 1).coerceIn(0, 6)]
            val months = byYear.getOrPut(y) { LinkedHashMap() }
            val days = months.getOrPut(m) { LinkedHashMap() }
            days.getOrPut(d) { mutableListOf() }.add(a)
            dayWeekday[y * 10000 + m * 100 + d] = wd
        }

        return byYear.map { (year, months) ->
            val monthList = months.map { (month, days) ->
                val dayList = days.map { (day, list) ->
                    DayGroup(
                        day = day,
                        weekdayLabel = dayWeekday[year * 10000 + month * 100 + day] ?: "",
                        articles = list,
                        count = list.size,
                    )
                }
                MonthGroup(
                    year = year,
                    month = month,
                    count = dayList.sumOf { it.count },
                    days = dayList,
                )
            }
            YearGroup(
                year = year,
                count = monthList.sumOf { it.count },
                months = monthList,
            )
        }
    }

    fun groupByRange(
        articles: List<Article>,
        range: TimelineRange,
        now: Long,
        zone: TimeZone = DEFAULT_ZONE,
    ): List<YearGroup> = groupSorted(filterByRange(articles, range, now, zone), zone)

    fun buildRows(
        years: List<YearGroup>,
        mode: TimelineViewMode,
        albumColumns: Int = 2,
    ): List<TimelineRow> = buildList {
        for (year in years) {
            add(TimelineRow.YearHeader(year.year, year.count))
            for (month in year.months) {
                add(TimelineRow.MonthHeader(year.year, month.month, month.count))
                for (day in month.days) {
                    add(TimelineRow.DayHeader(year.year, month.month, day.day, day.weekdayLabel, day.count))
                    when (mode) {
                        TimelineViewMode.LIST -> day.articles.forEach { add(TimelineRow.ArticleRow(it)) }
                        TimelineViewMode.ALBUM -> {
                            val key = "${year.year}-${month.month}-${day.day}"
                            day.articles.chunked(albumColumns.coerceAtLeast(1)).forEachIndexed { index, items ->
                                add(TimelineRow.AlbumRow(key, index, items))
                            }
                        }
                    }
                }
            }
        }
    }

    fun dayWindow(now: Long, zone: TimeZone = DEFAULT_ZONE): Pair<Long, Long> {
        val cal = Calendar.getInstance(zone, Locale.CHINA).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis
        cal.add(Calendar.DAY_OF_YEAR, 1)
        return start to cal.timeInMillis
    }
}

/** 时间线月份索引项（纯数据，供高亮策略单测） */
data class TimelineMonthIndexInfo(
    val key: String,
    val year: Int,
    val month: Int,
    val itemIndex: Int,
)

/**
 * 时间线右侧月份索引高亮策略：
 * 跨年跳转到某年首月时，LazyColumn 可能短暂/稳定地让该年的 YearHeader 成为首个可见项，
 * 此时若简单取「最后一个 itemIndex <= first」，会误高亮上一年最后一个月（off-by-one）。
 * 该策略将 YearHeader 归属到该年的第一个月，保证跳到 25/8 时高亮 25/8 而非 26/9。
 */
object TimelineIndexPolicy {
    fun activeMonthKey(
        firstVisibleItemIndex: Int,
        firstVisibleYearHeader: Int?,
        months: List<TimelineMonthIndexInfo>,
    ): String? {
        if (months.isEmpty()) return null
        if (firstVisibleYearHeader != null) {
            val firstMonthOfYear = months.firstOrNull { it.year == firstVisibleYearHeader }
            if (firstMonthOfYear != null) return firstMonthOfYear.key
        }
        return months.lastOrNull { it.itemIndex <= firstVisibleItemIndex }?.key ?: months.firstOrNull()?.key
    }
}
