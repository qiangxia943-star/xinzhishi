package com.xinzhishi.app.data

/**
 * 选区 ActionMode 接管策略（P2-1）：
 * - 只有当前页面确实由高亮引擎接管（已入库图文原文 + 页面就绪）才清空系统菜单；
 *   未入库/子页/错误页继续保留系统复制与取消。
 * - OEM 系统菜单在 120ms 内被异常销毁时，下一轮降级显示原生三项（高亮/批注/复制）；
 *   正常结束或未接管页面不进入降级模式。
 */
object ActionModeTakeoverPolicy {
    const val EARLY_DISMISS_MS = 120L

    fun shouldClearSystemMenu(canHostSelection: Boolean): Boolean = canHostSelection

    fun shouldShowFallbackOnCreate(fallbackArmed: Boolean, canHostSelection: Boolean): Boolean =
        fallbackArmed && canHostSelection

    fun shouldArmFallbackAfterDestroy(
        hostedFinishing: Boolean,
        canHostSelection: Boolean,
        elapsedMs: Long,
    ): Boolean = !hostedFinishing && canHostSelection && elapsedMs < EARLY_DISMISS_MS
}
