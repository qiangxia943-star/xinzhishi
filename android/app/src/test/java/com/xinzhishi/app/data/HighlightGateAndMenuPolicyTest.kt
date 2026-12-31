package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** P1-9 最终提交闸门（延迟捕获期间重载零迟到写入）与 P2-1 选区菜单接管降级策略。 */
class HighlightGateAndMenuPolicyTest {
    private val targetUrl = "https://mp.weixin.qq.com/s/target"
    private val isTarget: (String?) -> Boolean = { it == targetUrl }

    private fun denyNew(
        expectedArticleId: Long = 9L,
        currentArticleId: Long = 9L,
        type: String = "article",
        draftNav: Int = 3,
        currentNav: Int = 3,
        pageLoaded: Boolean = true,
        webError: Boolean = false,
        draftUrl: String? = targetUrl,
        currentUrl: String? = targetUrl,
        webViewUrl: String? = targetUrl,
        expectedEpoch: Long = 10L,
        currentEpoch: Long = 10L,
    ): String? = HighlightWriteGate.denyReasonForNew(
        expectedArticleId, currentArticleId, type, draftNav, currentNav,
        pageLoaded, webError, draftUrl, currentUrl, webViewUrl,
        isTarget, expectedEpoch, currentEpoch,
    )

    @Test
    fun p1_9NewHighlightAllowedOnlyWhenArticleNavPageUrlAndEpochAllStillMatch() {
        assertNull(denyNew())
        // 捕获后页面重载/切页：nav 或 epoch 变化即拒绝
        assertNotNull(denyNew(currentNav = 4))
        assertNotNull(denyNew(currentEpoch = 11L))
        // 延迟快照捕获期间重新加载：页面未就绪或进入异常页
        assertNotNull(denyNew(pageLoaded = false))
        assertNotNull(denyNew(webError = true))
        // 切到子页/离开原文 URL（包括捕获时 URL 或当前 WebView URL 变化）
        assertNotNull(denyNew(currentUrl = "https://mp.weixin.qq.com/s/target?from=sub"))
        assertNotNull(denyNew(webViewUrl = "https://mp.weixin.qq.com/s/other"))
        assertNotNull(denyNew(draftUrl = "https://mp.weixin.qq.com/s/other"))
        // 文章切换或类型不符
        assertNotNull(denyNew(currentArticleId = 10L))
        assertNotNull(denyNew(expectedArticleId = 0L))
        assertNotNull(denyNew(type = "pdf"))
        assertEquals("文章已变化，本次操作未保存", denyNew(currentArticleId = 10L))
        assertEquals("页面已变化，请重新选择文字", denyNew(currentNav = 4))
        assertEquals("操作已失效，请重试", denyNew(currentEpoch = 11L))
        assertEquals("页面已变化，请返回原文后重试", denyNew(pageLoaded = false))
        assertEquals("请返回原文后再操作", denyNew(currentUrl = "https://example.com/"))
        assertTrue(denyNew(webError = true)!!.contains("页面"))
    }

    @Test
    fun p1_9ExistingMutationRequiresSameArticleAndEpochEvenOnUnloadedPage() {
        assertNull(HighlightWriteGate.denyReasonForMutation(9L, 9L, 20L, 20L))
        assertEquals(
            "文章已变化，本次操作未保存",
            HighlightWriteGate.denyReasonForMutation(9L, 10L, 20L, 20L),
        )
        assertEquals(
            "操作已失效，请重试",
            HighlightWriteGate.denyReasonForMutation(9L, 9L, 20L, 21L),
        )
        assertEquals(
            "文章已变化，本次操作未保存",
            HighlightWriteGate.denyReasonForMutation(0L, 9L, 20L, 20L),
        )
    }

    @Test
    fun p2_1ActionModeOnlyClearsSystemMenuWhenTakenOverAndArmsFallbackOnlyEarly() {
        // 未接管（未入库/子页/错误页）：不清空系统菜单，保留复制与取消
        assertFalse(ActionModeTakeoverPolicy.shouldClearSystemMenu(false))
        assertFalse(ActionModeTakeoverPolicy.shouldShowFallbackOnCreate(true, false))
        // 已接管：清空系统菜单
        assertTrue(ActionModeTakeoverPolicy.shouldClearSystemMenu(true))
        assertTrue(ActionModeTakeoverPolicy.shouldShowFallbackOnCreate(true, true))
        assertFalse(ActionModeTakeoverPolicy.shouldShowFallbackOnCreate(false, true))
        // OEM 在 <120ms 内销毁系统 ActionMode → 下一轮降级显示高亮/批注/复制三项
        assertTrue(ActionModeTakeoverPolicy.shouldArmFallbackAfterDestroy(false, true, 50L))
        assertTrue(ActionModeTakeoverPolicy.shouldArmFallbackAfterDestroy(false, true, 119L))
        // 正常结束（>=120ms 或主动 finish）不进入降级
        assertFalse(ActionModeTakeoverPolicy.shouldArmFallbackAfterDestroy(false, true, 120L))
        assertFalse(ActionModeTakeoverPolicy.shouldArmFallbackAfterDestroy(true, true, 10L))
        // 未接管页面不误入降级
        assertFalse(ActionModeTakeoverPolicy.shouldArmFallbackAfterDestroy(false, false, 10L))
    }
}
