package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GPT 第三轮 R3 回归（P0-2 长公共引导语误贴甲组）：
 * 把上下文比较改为“当前段（截至 \n）内完整可比上下文，较短一侧必须整段吻合”，
 * 覆盖 11/12/13/15/32 单元、前缀/后缀两方向、删段与空格↔换行变体、甲乙对调。
 */
class HighlightRegressionR3Test {
    private fun annotation(
        id: Long,
        quote: String,
        start: Int,
        end: Int,
        prefix: String,
        suffix: String,
        hash: String,
        rule: Int = 1,
    ) = ArticleAnnotation(
        id = id, uuid = "u$id", articleId = 1, quote = quote, prefix = prefix, suffix = suffix,
        startOffset = start, endOffset = end, blockIndex = 0, contentHash = hash, textRuleVersion = rule,
        color = "blue", note = "", revision = 1, createdAt = id, updatedAt = id,
    )

    private val q = "本研究采用相同条件重复检测并记录实验结果"

    /** 构造“甲组：同一批次样品的检测结果为：Q。详见附表。\n乙组：同一批次样品的检测结果为：Q。详见附表。”并选中第二段。 */
    private fun buildLeadIn(lead: String): Triple<String, Int, String> {
        val lineA = "甲组：$lead：$q。详见附表。"
        val lineB = "乙组：$lead：$q。详见附表。"
        val norm = HighlightAnchorEngine.canonicalText("$lineA\n$lineB")
        val secondStart = norm.indexOf(q, norm.indexOf(q) + 1)
        return Triple(norm, secondStart, HighlightAnchorEngine.contentHash(norm))
    }

    @Test
    fun p0_2LongCommonLeadInNeverMisattachesAcrossGroups() {
        for ((firstLabel, secondLabel) in listOf("甲组" to "乙组", "乙组" to "甲组")) {
            val lead = "同一批次样品的检测结果为"
            val lineA = "$firstLabel：$lead：$q。详见附表。"
            val lineB = "$secondLabel：$lead：$q。详见附表。"
            val base = HighlightAnchorEngine.canonicalText("$lineA\n$lineB")
            val secondStart = base.indexOf(q, base.indexOf(q) + 1)
            val saved = annotation(
                7, q, secondStart, secondStart + q.length,
                prefix = base.substring(maxOf(0, secondStart - 32), secondStart),
                suffix = base.substring(secondStart + q.length, minOf(base.length, secondStart + q.length + 32)),
                hash = HighlightAnchorEngine.contentHash(base),
            )
            // 删除换行与整个第二行 → 只剩第一行（组别与所存冲突），绝不得 L2/L3 误贴
            val deleted = HighlightAnchorEngine.canonicalText(lineA)
            val del = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(deleted))
            assertTrue("delete second must not misattach: $del", del is HighlightAnchorEngine.AnchorResult.Unresolved)
            // 还原后只命中第二行 L1，锚点对象字段不变
            val restored = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(base)) as HighlightAnchorEngine.AnchorResult.Resolved
            assertEquals(HighlightAnchorEngine.MatchLevel.L1, restored.level)
            assertEquals(secondStart, restored.start)
            assertEquals(q, saved.quote)
            assertEquals(secondStart, saved.startOffset)
        }
    }

    @Test
    fun p0_2SegmentContextConflictRejectedAtLengths11_12_13_15_32_Prefix() {
        for (len in listOf(11, 12, 13, 15, 32)) {
            // 前缀侧组别冲突：甲/乙仅在首字符不同，其后 len-1 个单元完全相同（公共模板）。
            val filler = "同".repeat(len - 1)
            val lineA = "甲$filler$q。"
            val lineB = "乙$filler$q。"
            val base = HighlightAnchorEngine.canonicalText("$lineA\n$lineB")
            val secondStart = base.indexOf(q, base.indexOf(q) + 1)
            val saved = annotation(
                8, q, secondStart, secondStart + q.length,
                prefix = base.substring(maxOf(0, secondStart - len), secondStart),
                suffix = "。",
                hash = HighlightAnchorEngine.contentHash(base),
            )
            val deleted = HighlightAnchorEngine.canonicalText(lineA)
            val del = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(deleted))
            assertTrue("len=$len prefix conflict must be unresolved: $del", del is HighlightAnchorEngine.AnchorResult.Unresolved)
            // 还原仍 L1
            val back = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(base)) as HighlightAnchorEngine.AnchorResult.Resolved
            assertEquals(HighlightAnchorEngine.MatchLevel.L1, back.level)
            assertEquals(secondStart, back.start)
        }
    }

    @Test
    fun p0_2SegmentContextConflictRejectedAtLengths11_12_13_15_32_Suffix() {
        for (len in listOf(11, 12, 13, 15, 32)) {
            // 后缀侧组别冲突：甲/乙仅在首字符不同，其后 len-1 个单元完全相同。
            val filler = "同".repeat(len - 1)
            val lineA = "$q。甲$filler"
            val lineB = "$q。乙$filler"
            val base = HighlightAnchorEngine.canonicalText("$lineA\n$lineB")
            val secondStart = base.indexOf(q, base.indexOf(q) + 1)
            val saved = annotation(
                9, q, secondStart, secondStart + q.length,
                prefix = "",
                suffix = base.substring(secondStart + q.length, minOf(base.length, secondStart + q.length + len)),
                hash = HighlightAnchorEngine.contentHash(base),
            )
            val deleted = HighlightAnchorEngine.canonicalText(lineA)
            val del = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(deleted))
            assertTrue("len=$len suffix conflict must be unresolved: $del", del is HighlightAnchorEngine.AnchorResult.Unresolved)
        }
    }

    @Test
    fun p0_2DeleteSegmentAndSpaceNewlineVariantJointlyReject() {
        // 反例 2：Q 内插空格；删乙并把甲组空格换行 → 不得 L3 误贴甲
        val qSpaced = "本研究采用相同条件 重复检测并记录实验结果"
        val lead = "同一批次样品的检测结果为"
        val lineA = "甲组：$lead：$qSpaced。详见附表。"
        val lineB = "乙组：$lead：$qSpaced。详见附表。"
        val base = HighlightAnchorEngine.canonicalText("$lineA\n$lineB")
        val secondStart = base.indexOf(qSpaced, base.indexOf(qSpaced) + 1)
        val saved = annotation(
            10, qSpaced, secondStart, secondStart + qSpaced.length,
            prefix = base.substring(maxOf(0, secondStart - 32), secondStart),
            suffix = base.substring(secondStart + qSpaced.length, minOf(base.length, secondStart + qSpaced.length + 32)),
            hash = HighlightAnchorEngine.contentHash(base),
        )
        val qNl = qSpaced.replace(' ', '\n')
        val variantFirst = HighlightAnchorEngine.canonicalText("甲组：$lead：$qNl。详见附表。")
        val del = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(variantFirst))
        assertTrue("space->newline variant must not L3 misattach to 甲: $del", del is HighlightAnchorEngine.AnchorResult.Unresolved)

        // 反例 3：保留两组，仅乙组空格换行 → 联合比较命中乙组 L3（上下文完全吻合），不 L2 提前返回甲
        val variantSecond = HighlightAnchorEngine.canonicalText(
            "甲组：$lead：$qSpaced。详见附表。\n乙组：$lead：$qNl。详见附表。",
        )
        val res = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(variantSecond)) as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L3, res.level)
        assertEquals(variantSecond.indexOf(qNl), res.start)
    }

    @Test
    fun p0_1RootReplaceObserverTracksIdentityAndRebinds() {
        val js = HighlightJsPolicy.ENGINE_JS
        // 根身份追踪：稳定祖先挂载追踪观察器，检测 #js_content 引用被整体替换并重绑
        assertTrue(js.contains("var _watchedRoot = null;"))
        assertTrue(js.contains("var _rootObserver = null;"))
        assertTrue(js.contains("function installContentObserver(root)"))
        assertTrue(js.contains("function installRootObserver()"))
        assertTrue(js.contains("function handleRootChanged(newRoot)"))
        assertTrue(js.contains("if (cur === _watchedRoot) return;"))
        assertTrue(js.contains("handleRootChanged(cur);"))
        assertTrue(js.contains("_rootObserver.observe(anchor, { childList: true, subtree: true });"))
        // 根替换后：解绑旧根、失效克隆 mark、重绑新根、主动 dom_mutated
        assertTrue(js.contains("invalidateMarks();"))
        assertTrue(js.contains("if (newRoot) installContentObserver(newRoot);"))
        // 不再在已有观察器时直接返回（允许重绑新根）
        assertFalse(js.contains("if (_observer) return { ok: true };"))
    }
}
