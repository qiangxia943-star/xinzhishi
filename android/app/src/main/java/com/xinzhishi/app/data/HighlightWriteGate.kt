package com.xinzhishi.app.data

/**
 * 最终提交前的写入闸门（纯函数，单测可验证）：
 * - 新建批注必须仍处于捕获时的文章/导航/目标页面/就绪状态，且动作代次未被切页或新动作作废；
 * - 修改/删除已有批注只需文章一致与动作代次仍有效（未定位/异常页亦可编辑已有批注）。
 * 任何延迟捕获（例如等待离线快照最长 4 秒）结束后都重新过一次闸门，防止迟到写入。
 */
object HighlightWriteGate {
    fun denyReasonForNew(
        expectedArticleId: Long,
        currentArticleId: Long,
        expectedArticleType: String,
        draftNav: Int,
        currentNav: Int,
        pageLoaded: Boolean,
        webError: Boolean,
        draftCapturedUrl: String?,
        currentPageUrl: String?,
        webViewUrl: String?,
        isTargetUrl: (String?) -> Boolean,
        expectedEpoch: Long,
        currentEpoch: Long,
    ): String? {
        if (expectedArticleId <= 0L || currentArticleId != expectedArticleId) {
            return "文章已变化，本次操作未保存"
        }
        if (ItemType.fromKey(expectedArticleType) != ItemType.ARTICLE) {
            return "仅已入库图文文章支持划线高亮"
        }
        if (draftNav != currentNav) return "页面已变化，请重新选择文字"
        if (expectedEpoch != currentEpoch) return "操作已失效，请重试"
        if (!pageLoaded || webError) return "页面已变化，请返回原文后重试"
        if (!isTargetUrl(draftCapturedUrl) || !isTargetUrl(currentPageUrl) || !isTargetUrl(webViewUrl)) {
            return "请返回原文后再操作"
        }
        return null
    }

    fun sameAnnotation(row: ArticleAnnotation, target: ArticleAnnotation): Boolean =
        row.id == target.id && row.articleId == target.articleId && row.uuid == target.uuid

    fun matchesOptimistic(row: ArticleAnnotation, target: ArticleAnnotation, color: HighlightColor): Boolean =
        sameAnnotation(row, target) && row.revision == target.revision && row.color == color.key

    fun denyReasonForMutation(
        expectedArticleId: Long,
        currentArticleId: Long,
        expectedEpoch: Long,
        currentEpoch: Long,
    ): String? {
        if (expectedArticleId <= 0L || currentArticleId != expectedArticleId) {
            return "文章已变化，本次操作未保存"
        }
        if (expectedEpoch != currentEpoch) return "操作已失效，请重试"
        return null
    }

    /**
     * P1-9：回调消费前（DB 写完成返回后、主线程改列表/详情/回滚前）的动作代次与文章归属复核。
     * 过期（代次已变或已切到其它文章）即不得改 UI，由当前代次重读库；已落库的过期写由当前代次覆盖。
     */
    fun isCallbackCurrent(
        expectedEpoch: Long,
        currentEpoch: Long,
        expectedArticleId: Long,
        currentArticleId: Long,
    ): Boolean = expectedEpoch == currentEpoch &&
        expectedArticleId > 0L &&
        expectedArticleId == currentArticleId
}

/**
 * 仓库写入闸门执行器（P1-9）：
 * 批注写操作在持有仓库互斥锁后、执行 DB 写入前调用调用方传入的 guard 复核
 * （导航代次/动作 epoch/文章归属等可失效状态）；guard 返回非空原因即走 denied 分支，绝不写库。
 * 生产仓库与 JVM 确定性并发测试共用同一实现（测试用 latch 暂停在进入锁之前，触发 onPageStarted 后放行）。
 */
class GuardedMutationLock(private val lock: Any = Any()) {
    fun <T> locked(block: () -> T): T = synchronized(lock) { block() }

    fun <T> locked(
        guard: (() -> String?)?,
        denied: (String) -> T,
        block: () -> T,
    ): T = synchronized(lock) {
        val reason = guard?.invoke()
        if (reason != null) denied(reason) else block()
    }
}
