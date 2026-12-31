package com.xinzhishi.app.data

/**
 * 文章阅读页顶部「应用栏 + 标题/摘要信息区」随 WebView 滚动收起的判定策略（纯 Kotlin，可 JVM 单测）：
 * - 手指上滑（阅读往下推进，scrollY 增大）且离开顶部超过 [collapseMinScrollPx] → 收起；
 * - 收起后，手指下滑回看（scrollY 减小）累计超过 [expandDeltaPx]，或回到顶部 [topPx] 以内 → 恢复；
 * - 每次状态切换后 [guardMs] 内忽略滚动事件，避免应用栏高度变化引起 WebView 视口高度/滚动钳制而抖动；
 * - 新页面/回到顶部时由调用方 [reset]。
 */
class ReaderChromeCollapsePolicy(
    private val collapseMinScrollPx: Int = DEFAULT_COLLAPSE_MIN_SCROLL_PX,
    private val expandDeltaPx: Int = DEFAULT_EXPAND_DELTA_PX,
    private val topPx: Int = DEFAULT_TOP_PX,
    private val guardMs: Long = DEFAULT_GUARD_MS,
) {
    companion object {
        /** WebView scrollY 为 CSS 像素；约 36 CSS px 起才允许收起，防止短文章/顶部抖动误触发 */
        const val DEFAULT_COLLAPSE_MIN_SCROLL_PX = 36
        /** 收起后向下滑回累计超过该距离才恢复，过滤手指抖动 */
        const val DEFAULT_EXPAND_DELTA_PX = 14
        /** 回到顶部该像素范围以内必须恢复显示 */
        const val DEFAULT_TOP_PX = 4
        /** 折叠/展开动画时长（Motion.STANDARD=250ms）+ 余量，期间忽略自身布局引起的滚动事件 */
        const val DEFAULT_GUARD_MS = 420L
    }

    private var collapsed = false
    private var lastToggleAtMs = Long.MIN_VALUE
    private var reverseDistance = 0

    val isCollapsed: Boolean get() = collapsed

    /** 强制恢复为展开（新页面 / 回到顶部）；返回是否需要调用方同步 UI 状态 */
    fun reset(): Boolean {
        lastToggleAtMs = Long.MIN_VALUE
        reverseDistance = 0
        if (!collapsed) return false
        collapsed = false
        return true
    }

    /**
     * 处理一次 WebView onScrollChanged；返回值：
     * `true` = 需要收起，`false` = 需要展开，`null` = 保持现状（含动画保护期）。
     * 调用方仅在实际返回非 null 时更新 Compose 状态，避免每帧滚动触发重组。
     */
    fun onScroll(scrollY: Int, oldScrollY: Int, nowMs: Long): Boolean? {
        if (lastToggleAtMs != Long.MIN_VALUE && nowMs >= lastToggleAtMs && nowMs - lastToggleAtMs < guardMs) {
            return null
        }
        val delta = scrollY - oldScrollY
        if (!collapsed) {
            if (scrollY > collapseMinScrollPx && delta > 0) {
                collapsed = true
                lastToggleAtMs = nowMs
                reverseDistance = 0
                return true
            }
            return null
        }
        if (scrollY <= topPx) {
            collapsed = false
            lastToggleAtMs = nowMs
            reverseDistance = 0
            return false
        }
        if (delta < 0) {
            reverseDistance += -delta
            if (reverseDistance >= expandDeltaPx) {
                collapsed = false
                lastToggleAtMs = nowMs
                reverseDistance = 0
                return false
            }
        } else if (delta > 0) {
            reverseDistance = 0
        }
        return null
    }
}
