package com.xinzhishi.app.data

/**
 * 推荐源列表折叠摘要策略（v3.2.1）：
 * - 折叠态：状态点/状态文字 + 失败原因（若有）或最近条目日期 + 更新节奏；
 * - 展开态：上次成功、上次尝试、最近条目、节奏、该源提示。
 */
object RecommendSourceSummaryPolicy {
    fun collapsedLine(
        healthLabel: String,
        errorText: String?,
        latestItemDate: String?,
        rhythm: String,
    ): String {
        val second = when {
            !errorText.isNullOrBlank() -> errorText
            !latestItemDate.isNullOrBlank() -> "最近 $latestItemDate"
            healthLabel.contains("尚未") -> "尚无条目"
            else -> "尚未尝试"
        }
        val tail = if (rhythm.isBlank()) "" else " · $rhythm"
        return "状态：$healthLabel · $second$tail"
    }

    fun detailLines(
        lastSuccess: String?,
        lastAttempt: String?,
        errorText: String?,
        latestItemDate: String?,
        rhythm: String,
        note: String?,
    ): List<String> = buildList {
        if (!lastSuccess.isNullOrBlank()) add("上次成功：$lastSuccess")
        if (!errorText.isNullOrBlank()) {
            add("上次尝试：" + (lastAttempt ?: "未知") + " · " + errorText)
        } else if (!lastAttempt.isNullOrBlank()) {
            add("上次尝试：$lastAttempt")
        }
        add("最近条目：" + (latestItemDate ?: "—") + " · 节奏：" + rhythm.ifBlank { "—" })
        if (!note.isNullOrBlank()) add(note)
    }
}
