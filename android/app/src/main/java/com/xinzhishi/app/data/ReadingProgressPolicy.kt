package com.xinzhishi.app.data

import kotlin.math.roundToInt

/**
 * 阅读进度纯逻辑（可 JVM 单测）：
 * - 0..100 归一化与展示文案（0% 不喧宾夺主，≥95% 显示「已读完」）；
 * - 落库只允许更新 progress_percent / last_read_at 两列（按列局部更新，避免覆盖并发编辑列）；
 * - WebView 滚动像素 → 百分比换算；
 * - 300ms 节流器：连续滚动最多约每 300ms 写库一次，退出时 flush 兜底。
 */
object ReadingProgressPolicy {
    const val FINISHED_THRESHOLD = 95
    const val THROTTLE_MS = 300L

    /** 阅读进度落库只允许触达的列（按列局部更新） */
    val UPDATE_COLUMNS: List<String> = listOf("progress_percent", "last_read_at")

    fun normalize(percent: Int): Int = percent.coerceIn(0, 100)

    fun isFinished(percent: Int): Boolean = normalize(percent) >= FINISHED_THRESHOLD

    fun hasVisibleProgress(percent: Int): Boolean = normalize(percent) > 0

    /** 首页横条/卡片、时间线的紧凑标签：0% 返回 null；≥95% 返回「已读完」 */
    fun compactLabel(percent: Int): String? {
        val p = normalize(percent)
        return when {
            p <= 0 -> null
            isFinished(p) -> "已读完"
            else -> "$p%"
        }
    }

    /** 速览抽屉/阅读进度条的详细标签 */
    fun detailLabel(percent: Int): String {
        val p = normalize(percent)
        return when {
            p <= 0 -> "尚未开始阅读"
            isFinished(p) -> "已读完 · $p%"
            else -> "已读 $p%"
        }
    }

    /** 阅读页自动续读提示：「已回到上次阅读位置 X%」；0% 不提示 */
    fun restoreBannerText(percent: Int): String? {
        val p = normalize(percent)
        if (p <= 0) return null
        return "已回到上次阅读位置 $p%"
    }

    /** 进度局部更新映射：仅含 UPDATE_COLUMNS 两列且带安全范围 */
    fun progressValues(percent: Int, lastReadAt: Long): Map<String, Any> = linkedMapOf(
        "progress_percent" to normalize(percent),
        "last_read_at" to lastReadAt.coerceAtLeast(0L),
    )

    /** 与进度上报共用原生像素坐标。布局或可滚动内容尚未就绪时等待下一次测量。 */
    fun restoreOffset(percent: Int, range: Int, extent: Int): Int? {
        if (extent <= 0 || range <= extent) return null
        return ((range - extent) * (normalize(percent) / 100.0)).roundToInt()
    }

    /** WebView 滚动位置 → 0..100 百分比；无滚动空间或位于顶部返回 0 */
    fun percentFromScroll(scrollY: Int, range: Int, extent: Int): Int {
        val max = range - extent
        if (max <= 0 || scrollY <= 0) return 0
        val ratio = scrollY.toDouble() / max.toDouble() * 100.0
        return ratio.roundToInt().coerceIn(0, 100)
    }
}

enum class ProgressSaveDecision {
    /** 达到 300ms 节流窗口：立即落库 */
    SAVE_NOW,

    /** 节流窗口内：记录待写值，由调用方延迟/退出时兜底写入 */
    SAVE_LATER,

    /** 与已保存/待写值相同：无需写库 */
    NONE,
}

/**
 * 阅读进度节流器（纯 Kotlin，可单测）：
 * - 首次 / 距上次保存 ≥ minIntervalMs 且值变化 → SAVE_NOW；
 * - 窗口内变化 → SAVE_LATER（记下最新值，不每次写库）；
 * - 相同值 → NONE；退出时可 flushValue 强制取最新待写值。
 */
class ReadingProgressThrottle(val minIntervalMs: Long = ReadingProgressPolicy.THROTTLE_MS) {
    private var lastSavedPercent: Int? = null
    private var lastSaveAtMs: Long = Long.MIN_VALUE
    private var pendingPercent: Int? = null

    val savedPercent: Int?
        get() = lastSavedPercent

    val pending: Int?
        get() = pendingPercent

    fun reset(initialPercent: Int? = null) {
        lastSavedPercent = initialPercent?.let { ReadingProgressPolicy.normalize(it) }
        lastSaveAtMs = Long.MIN_VALUE
        pendingPercent = null
    }

    fun onProgress(rawPercent: Int, nowMs: Long): ProgressSaveDecision {
        val p = ReadingProgressPolicy.normalize(rawPercent)
        if (p == lastSavedPercent && pendingPercent == null) return ProgressSaveDecision.NONE
        if (p == pendingPercent) return ProgressSaveDecision.NONE
        return if (lastSavedPercent == null || lastSaveAtMs == Long.MIN_VALUE || nowMs - lastSaveAtMs >= minIntervalMs) {
            markSaved(p, nowMs)
            ProgressSaveDecision.SAVE_NOW
        } else {
            pendingPercent = p
            ProgressSaveDecision.SAVE_LATER
        }
    }

    /** 节流窗口到点后取待写值；未到点或无有效变化返回 null */
    fun takePendingIfDue(nowMs: Long): Int? {
        val p = pendingPercent ?: return null
        if (p == lastSavedPercent) {
            pendingPercent = null
            return null
        }
        if (lastSavedPercent == null || lastSaveAtMs == Long.MIN_VALUE || nowMs - lastSaveAtMs >= minIntervalMs) {
            pendingPercent = null
            markSaved(p, nowMs)
            return p
        }
        return null
    }

    /** 退出（onPause/onDestroy）兜底：不等待节流窗口，返回与上次保存不同的最新值 */
    fun flushValue(rawLatest: Int?): Int? {
        val p = rawLatest?.let { ReadingProgressPolicy.normalize(it) } ?: return null
        return if (p == lastSavedPercent) null else p
    }

    fun markSaved(percent: Int, nowMs: Long) {
        lastSavedPercent = ReadingProgressPolicy.normalize(percent)
        lastSaveAtMs = nowMs
        // 保存新值后旧的待写值一律失效，防止已被新值取代的旧 pending 之后又被写回
        pendingPercent = null
    }

    /** 距下一次可立即保存还需等待的毫秒数 */
    fun remainingDelayMs(nowMs: Long): Long {
        if (lastSavedPercent == null || lastSaveAtMs == Long.MIN_VALUE) return 0L
        return (minIntervalMs - (nowMs - lastSaveAtMs)).coerceAtLeast(0L)
    }
}

/**
 * 阅读进度落库的 URL 守卫：仅当 WebView 主页面仍与原文章 URL 一致时才记录滚动进度，
 * 防止跟随站内链接跳转到其他页面后把子页面进度串写回原文章。
 */
object ReadingProgressUrlPolicy {
    fun normalizeForCompare(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return ""
        // 同一文章 URL 的 #fragment 差异不视为不同页面；query/host/path 任何差异都视为不同 URL
        val hash = text.indexOf('#')
        return if (hash >= 0) text.substring(0, hash) else text
    }

    fun shouldTrackProgress(currentUrl: String?, originalUrl: String): Boolean {
        val current = normalizeForCompare(currentUrl)
        val original = normalizeForCompare(originalUrl)
        if (current.isEmpty() || original.isEmpty()) return false
        return current == original
    }
}

/**
 * 阅读进度写入仲裁器（纯 Kotlin，可单测）：
 * 每次调度新写入绑定单调递增 seq；只接受 seq 大于上次已接受值的写入，
 * 迟到旧任务（如 1602ms 才到达的 55%，seq 更小）一律忽略，绝不回退覆盖已保存的新 60%。
 */
class ReadingProgressWriteArbiter {
    private var lastSeq: Long = 0L
    private var currentPercent: Int = 0

    fun lastSeq(): Long = lastSeq

    fun currentPercent(): Int = currentPercent

    fun shouldAccept(seq: Long): Boolean = seq > lastSeq

    fun commit(seq: Long, percent: Int): Int {
        lastSeq = seq
        currentPercent = ReadingProgressPolicy.normalize(percent)
        return currentPercent
    }

    /** 便捷入口：接受则更新并返回写入的归一化百分比，过期/重复 seq 返回 null */
    fun tryApply(seq: Long, percent: Int): Int? =
        if (!shouldAccept(seq)) null else commit(seq, percent)
}
