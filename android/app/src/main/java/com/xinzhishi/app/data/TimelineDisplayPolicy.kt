package com.xinzhishi.app.data

/** 时间线显示口径策略（v3.2.1）：去掉重复年份头，月份 sticky 头与顶栏总数共用同一数据源。 */
object TimelineDisplayPolicy {
    /** 顶栏总数 = 当前筛选结果按年分组后的全部条目数（与年月日分组求和一致）。 */
    fun totalCount(years: List<YearGroup>): Int = years.sumOf { it.count }

    /** 合并后的月份吸顶头：2026年12月 · 16 篇 */
    fun monthHeaderLabel(year: Int, month: Int, count: Int): String =
        "${year}年${month}月 · ${count} 篇"

    /** 日期分组单行头：12月29日 周二 · 2 篇 */
    fun dayHeaderLabel(month: Int, day: Int, weekday: String, count: Int): String = buildString {
        append(month).append("月").append(day).append("日")
        if (weekday.isNotBlank()) append(" ").append(weekday)
        append(" · ").append(count).append(" 篇")
    }

    /** 月份索引导航项文案：2026年12月 · 16 篇 */
    fun monthIndexLabel(year: Int, month: Int, count: Int): String =
        "${year}年${month}月 · ${count} 篇"
}
