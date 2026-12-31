package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendSourceSummaryPolicyTest {
    @Test
    fun collapsedLineKeepsStatusErrorOrLatestDateAndCadence() {
        val err = RecommendSourceSummaryPolicy.collapsedLine(
            healthLabel = "失败",
            errorText = "服务器返回 HTTP 503，稍后自动重试",
            latestItemDate = "2026-12-21",
            rhythm = "约每 6 小时",
        )
        assertTrue(err.contains("状态：失败"))
        assertTrue(err.contains("HTTP 503"))
        assertTrue(err.contains("约每 6 小时"))

        val ok = RecommendSourceSummaryPolicy.collapsedLine(
            healthLabel = "已过期",
            errorText = null,
            latestItemDate = "2026-12-21",
            rhythm = "约每 6 小时 / 每日多更",
        )
        assertTrue(ok.contains("状态：已过期"))
        assertTrue(ok.contains("最近 2026-12-21"))
        assertTrue(ok.contains("约每 6 小时 / 每日多更"))
        assertFalse(ok.contains("上次成功"))

        val never = RecommendSourceSummaryPolicy.collapsedLine(
            healthLabel = "尚未尝试",
            errorText = null,
            latestItemDate = null,
            rhythm = "约每 6 小时",
        )
        assertTrue(never.contains("尚未尝试"))
        assertTrue(never.contains("约每 6 小时"))
    }

    @Test
    fun detailLinesShowFullTechnicalInfoOnlyWhenExpanded() {
        val lines = RecommendSourceSummaryPolicy.detailLines(
            lastSuccess = "2026-12-21 03:51",
            lastAttempt = "2026-12-30 04:20",
            errorText = "请求超时（>25 秒）",
            latestItemDate = "2026-12-21",
            rhythm = "约每 6 小时",
            note = "科学网新闻原文为 HTTP，将交外部浏览器打开",
        )
        assertTrue(lines.any { it.contains("上次成功：2026-12-21 03:51") })
        assertTrue(lines.any { it.contains("上次尝试：2026-12-30 04:20") && it.contains("请求超时") })
        assertTrue(lines.any { it.contains("最近条目：2026-12-21") && it.contains("节奏：约每 6 小时") })
        assertTrue(lines.any { it.contains("科学网新闻原文为 HTTP") })

        val okLines = RecommendSourceSummaryPolicy.detailLines(
            lastSuccess = "2026-12-21 03:51",
            lastAttempt = null,
            errorText = null,
            latestItemDate = null,
            rhythm = "约每 6 小时",
            note = null,
        )
        assertEquals(2, okLines.size)
        assertTrue(okLines.any { it.contains("最近条目：—") })
    }
}
