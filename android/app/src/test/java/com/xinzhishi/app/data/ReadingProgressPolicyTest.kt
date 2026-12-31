package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingProgressPolicyTest {
    @Test
    fun restoreUsesTheCurrentViewportAndDocHeight() {
        assertNull(ReadingProgressPolicy.restoreOffset(42, 784, 0))
        assertNull(ReadingProgressPolicy.restoreOffset(42, 485, 485))
        assertEquals(105, ReadingProgressPolicy.restoreOffset(42, 784, 534))
        assertEquals(126, ReadingProgressPolicy.restoreOffset(42, 784, 485))
        assertEquals(764, ReadingProgressPolicy.restoreOffset(42, 2304, 485))
        assertEquals(1819, ReadingProgressPolicy.restoreOffset(100, 2304, 485))
        assertEquals(99999999, ReadingProgressPolicy.restoreOffset(101, 100000000, 1))
    }

    @Test
    fun normalizesAndFormatsProgressLabels() {
        assertEquals(0, ReadingProgressPolicy.normalize(-5))
        assertEquals(100, ReadingProgressPolicy.normalize(150))
        assertEquals(42, ReadingProgressPolicy.normalize(42))
        assertEquals(100, ReadingProgressPolicy.normalize(100))

        // 0% 不喧宾夺主：紧凑标签为 null，详细标签为尚未开始，续读提示不出现
        assertNull(ReadingProgressPolicy.compactLabel(0))
        assertNull(ReadingProgressPolicy.compactLabel(-1))
        assertEquals("尚未开始阅读", ReadingProgressPolicy.detailLabel(0))
        assertNull(ReadingProgressPolicy.restoreBannerText(0))
        assertFalse(ReadingProgressPolicy.hasVisibleProgress(0))

        // 1..94%：百分比
        assertEquals("1%", ReadingProgressPolicy.compactLabel(1))
        assertEquals("42%", ReadingProgressPolicy.compactLabel(42))
        assertEquals("94%", ReadingProgressPolicy.compactLabel(94))
        assertFalse(ReadingProgressPolicy.isFinished(94))
        assertEquals("已读 42%", ReadingProgressPolicy.detailLabel(42))
        assertEquals("已回到上次阅读位置 42%", ReadingProgressPolicy.restoreBannerText(42))
        assertTrue(ReadingProgressPolicy.hasVisibleProgress(42))

        // ≥95%：已完成
        assertTrue(ReadingProgressPolicy.isFinished(95))
        assertTrue(ReadingProgressPolicy.isFinished(100))
        assertEquals("已读完", ReadingProgressPolicy.compactLabel(95))
        assertEquals("已读完", ReadingProgressPolicy.compactLabel(100))
        assertEquals("已读完 · 100%", ReadingProgressPolicy.detailLabel(100))
        assertEquals("已读完 · 95%", ReadingProgressPolicy.detailLabel(95))
        assertEquals(100, ReadingProgressPolicy.normalize(120))
    }

    @Test
    fun progressValuesOnlyTouchAllowedColumnsAndStayInRange() {
        assertEquals(listOf("progress_percent", "last_read_at"), ReadingProgressPolicy.UPDATE_COLUMNS)
        val values = ReadingProgressPolicy.progressValues(150, -10L)
        // 只允许更新这两列，按列局部更新，不覆盖摘要/标签/文件夹/已读/星标/封面等并发编辑列
        assertEquals(ReadingProgressPolicy.UPDATE_COLUMNS, values.keys.toList())
        assertEquals(100, values["progress_percent"])
        assertEquals(0L, values["last_read_at"])
        for (forbidden in listOf("title", "summary", "tags", "folder_id", "is_read", "is_starred", "cover_path", "read_at", "item_type")) {
            assertFalse("progress update must not touch $forbidden", values.containsKey(forbidden))
        }
        val normal = ReadingProgressPolicy.progressValues(42, 1_700_000_000_000L)
        assertEquals(42, normal["progress_percent"])
        assertEquals(1_700_000_000_000L, normal["last_read_at"])
    }

    @Test
    fun percentFromScrollHandlesBoundsAndZeroScrollableRange() {
        assertEquals(0, ReadingProgressPolicy.percentFromScroll(0, 2000, 1000))
        assertEquals(50, ReadingProgressPolicy.percentFromScroll(500, 2000, 1000))
        assertEquals(100, ReadingProgressPolicy.percentFromScroll(1000, 2000, 1000))
        assertEquals(100, ReadingProgressPolicy.percentFromScroll(1500, 2000, 1000))
        assertEquals(0, ReadingProgressPolicy.percentFromScroll(-30, 2000, 1000))
        // 内容不足以滚动：始终 0，不误报 100%
        assertEquals(0, ReadingProgressPolicy.percentFromScroll(50, 1000, 1000))
        assertEquals(0, ReadingProgressPolicy.percentFromScroll(50, 800, 1000))
        // 四舍五入
        assertEquals(33, ReadingProgressPolicy.percentFromScroll(333, 2000, 1000))
        assertEquals(67, ReadingProgressPolicy.percentFromScroll(667, 2000, 1000))
    }

    @Test
    fun throttleSavesImmediatelyThenDefersWithinWindowAndWritesTrailingLatest() {
        val throttle = ReadingProgressThrottle(300L)
        throttle.reset(null)

        // 首次进度立即写库
        assertEquals(ProgressSaveDecision.SAVE_NOW, throttle.onProgress(10, 1000L))
        assertEquals(10, throttle.savedPercent)
        assertNull(throttle.pending)

        // 相同值不重复写
        assertEquals(ProgressSaveDecision.NONE, throttle.onProgress(10, 1100L))
        assertEquals(ProgressSaveDecision.NONE, throttle.onProgress(10, 2000L))

        // 300ms 窗口内连续滚动只记待写最新值，不每次写库
        assertEquals(ProgressSaveDecision.SAVE_LATER, throttle.onProgress(20, 1200L))
        assertEquals(10, throttle.savedPercent)
        assertEquals(20, throttle.pending)
        assertEquals(ProgressSaveDecision.SAVE_LATER, throttle.onProgress(25, 1250L))
        assertEquals(25, throttle.pending)
        assertEquals(ProgressSaveDecision.NONE, throttle.onProgress(25, 1260L))

        // 未到窗口不写；到点后写入最新值 25（只写一次）
        assertNull(throttle.takePendingIfDue(1299L))
        assertEquals(25, throttle.takePendingIfDue(1300L))
        assertEquals(25, throttle.savedPercent)
        assertNull(throttle.pending)
        assertNull(throttle.takePendingIfDue(1300L))

        // 窗口已过（距上次保存 1300→1400 不足；1500→1600 已过）再次立即写
        assertEquals(ProgressSaveDecision.SAVE_LATER, throttle.onProgress(30, 1400L))
        assertEquals(30, throttle.pending)
        assertEquals(30, throttle.takePendingIfDue(1600L))
        assertEquals(ProgressSaveDecision.SAVE_NOW, throttle.onProgress(40, 1900L))
        assertEquals(40, throttle.savedPercent)
    }

    @Test
    fun flushOnExitWritesLatestPendingEvenWithinThrottleWindow() {
        val throttle = ReadingProgressThrottle(300L)
        throttle.reset(50)
        // 恢复到 50% 后未滚动：flush 不重复写
        assertNull(throttle.flushValue(50))
        assertNull(throttle.flushValue(null))

        // 复位后首次变化立即可写（不受 MIN_VALUE 溢出影响）
        assertEquals(ProgressSaveDecision.SAVE_NOW, throttle.onProgress(58, 2000L))
        assertEquals(58, throttle.savedPercent)
        // 窗口内滚到 60% 尚未到点退出：flush 兜底必须落库 60
        assertEquals(ProgressSaveDecision.SAVE_LATER, throttle.onProgress(60, 2050L))
        assertEquals(60, throttle.pending)
        assertEquals(60, throttle.flushValue(60))
        // 落库后不再重复写
        throttle.markSaved(60, 2060L)
        assertNull(throttle.flushValue(60))

        // 超出范围夹取 + 复位
        throttle.reset(null)
        assertEquals(ProgressSaveDecision.SAVE_NOW, throttle.onProgress(150, 0L))
        assertEquals(100, throttle.savedPercent)
        assertEquals(ProgressSaveDecision.SAVE_LATER, throttle.onProgress(-5, 1L))
        assertEquals(0, throttle.pending)
        assertEquals(0, throttle.takePendingIfDue(300L))
        assertEquals(0, throttle.savedPercent)
    }

    @Test
    fun throttleRemainingDelayAndResetSemantics() {
        val throttle = ReadingProgressThrottle(300L)
        assertEquals(0L, throttle.remainingDelayMs(1000L))
        throttle.reset(40)
        assertEquals(ProgressSaveDecision.NONE, throttle.onProgress(40, 10L))
        assertEquals(0L, throttle.remainingDelayMs(10L)) // 复位后首次变化可立即写
        assertEquals(ProgressSaveDecision.SAVE_NOW, throttle.onProgress(41, 10L))
        assertEquals(300L, throttle.remainingDelayMs(10L))
        assertEquals(200L, throttle.remainingDelayMs(110L))
        assertEquals(0L, throttle.remainingDelayMs(400L))
        assertNotNull(throttle.savedPercent)
    }

    @Test
    fun lateOldProgressWritesNeverOverwriteNewerValue() {
        // 模拟 40% → 55% → 60% 的写入顺序，其中 40/55 的旧延迟任务迟到（低 seq）不得覆盖 60%
        val arbiter = ReadingProgressWriteArbiter()
        assertEquals(40, arbiter.tryApply(seq = 1L, percent = 40))
        assertEquals(55, arbiter.tryApply(seq = 2L, percent = 55))
        assertEquals(60, arbiter.tryApply(seq = 3L, percent = 60))
        assertEquals(60, arbiter.currentPercent())
        assertEquals(3L, arbiter.lastSeq())

        // 1602ms 才到达的旧 55% 与更旧的 40% 必须被忽略
        assertNull(arbiter.tryApply(seq = 2L, percent = 55))
        assertNull(arbiter.tryApply(seq = 1L, percent = 40))
        assertNull(arbiter.tryApply(seq = 0L, percent = 10))
        assertNull(arbiter.tryApply(seq = 3L, percent = 61))
        assertEquals(60, arbiter.currentPercent())
        assertEquals(3L, arbiter.lastSeq())

        // 更大的 seq 才允许推进（用户继续阅读到 72%）
        assertEquals(72, arbiter.tryApply(seq = 4L, percent = 72))
        assertNull(arbiter.tryApply(seq = 3L, percent = 60))
        assertEquals(72, arbiter.currentPercent())
    }

    @Test
    fun urlGuardRejectsSubpageAndDifferentArticleUrls() {
        val original = "https://mp.weixin.qq.com/s/abc123"
        assertTrue(ReadingProgressUrlPolicy.shouldTrackProgress(original, original))
        // 同一 URL 仅 fragment 差异仍视为同一文章
        assertTrue(ReadingProgressUrlPolicy.shouldTrackProgress("$original#wechat_redirect", original))
        assertTrue(ReadingProgressUrlPolicy.shouldTrackProgress(original, "$original#rd"))
        // 站内链接/其他文章/query/host/path/协议差异一律拒写
        assertFalse(ReadingProgressUrlPolicy.shouldTrackProgress("https://mp.weixin.qq.com/s/other", original))
        assertFalse(ReadingProgressUrlPolicy.shouldTrackProgress("http://10.0.2.2:8790/other.html", "http://10.0.2.2:8790/tall.html"))
        assertFalse(ReadingProgressUrlPolicy.shouldTrackProgress("http://10.0.2.2:8790/tall.html?from=sub", "http://10.0.2.2:8790/tall.html"))
        assertFalse(ReadingProgressUrlPolicy.shouldTrackProgress("http://evil.example/tall.html", "http://10.0.2.2:8790/tall.html"))
        assertFalse(ReadingProgressUrlPolicy.shouldTrackProgress("https://10.0.2.2:8790/tall.html", "http://10.0.2.2:8790/tall.html"))
        assertFalse(ReadingProgressUrlPolicy.shouldTrackProgress(null, original))
        assertFalse(ReadingProgressUrlPolicy.shouldTrackProgress("", original))
        assertFalse(ReadingProgressUrlPolicy.shouldTrackProgress(original, ""))
        assertFalse(ReadingProgressUrlPolicy.shouldTrackProgress("   ", "   "))
    }

    @Test
    fun markSavedClearsPendingSoSupersededValueCannotReturn() {
        val throttle = ReadingProgressThrottle(300L)
        throttle.reset(null)
        // 首次 10 立即落库（t=0）
        assertEquals(ProgressSaveDecision.SAVE_NOW, throttle.onProgress(10, 0L))
        // 300ms 窗口内 55 记待写
        assertEquals(ProgressSaveDecision.SAVE_LATER, throttle.onProgress(55, 100L))
        assertEquals(55, throttle.pending)
        // 窗口已过，60 立即落库：旧的待写 55 必须被清掉，不能之后又被 takePendingIfDue 写回
        assertEquals(ProgressSaveDecision.SAVE_NOW, throttle.onProgress(60, 500L))
        assertEquals(60, throttle.savedPercent)
        assertNull(throttle.pending)
        assertNull(throttle.takePendingIfDue(900L))
        assertEquals(60, throttle.savedPercent)
    }
}
