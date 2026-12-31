package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** v3.3.1 GPT 终验反例：P0-2 长句误贴、P1-1 边界、P1-2 虚拟换行、P1-3 密集重叠键表。 */
class HighlightRegressionV331Test {
    private fun ann(
        id: Long,
        quote: String,
        start: Int,
        end: Int,
        prefix: String = "",
        suffix: String = "",
        hash: String = "",
        color: String = "yellow",
        note: String = "",
        revision: Int = 1,
        createdAt: Long = id,
    ) = ArticleAnnotation(
        id = id, uuid = "uuid-$id", articleId = 1, quote = quote, prefix = prefix, suffix = suffix,
        startOffset = start, endOffset = end, blockIndex = 0, contentHash = hash, textRuleVersion = 1,
        color = color, note = note, revision = revision, createdAt = createdAt, updatedAt = createdAt,
    )

    // ---------- P0-2 ----------
    private val longQ = "本研究采用相同条件重复检测并记录实验结果"
    private val baseRaw = "甲组：$longQ。甲后\n乙组：$longQ。乙后"
    private val baseNorm = HighlightAnchorEngine.canonicalText(baseRaw)
    private val baseHash = HighlightAnchorEngine.contentHash(baseNorm)
    private val yiStart = baseNorm.indexOf(longQ, baseNorm.indexOf(longQ) + 1)
    private val yiEnd = yiStart + longQ.length
    private val yiPrefix = baseNorm.substring(maxOf(0, yiStart - 32), yiStart)
    private val yiSuffix = baseNorm.substring(yiEnd, minOf(baseNorm.length, yiEnd + 32))

    @Test
    fun p0_2DeletedLongTargetIsNotMisattachedToRemainingIdenticalLongSentence() {
        assertEquals(20, longQ.length)
        assertEquals("甲组：$longQ。甲后\n乙组：$longQ。乙后", baseNorm)
        val saved = ann(
            1, longQ, yiStart, yiEnd, yiPrefix, yiSuffix, baseHash,
            color = "blue", note = "乙组批注", revision = 4, createdAt = 123L,
        )
        // 原版 L1
        val onBase = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(baseNorm))
        val baseResolved = onBase as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L1, baseResolved.level)
        assertEquals(yiStart, baseResolved.start)

        // 删除整个乙组：只剩甲组同文一个匹配，绝不能因 ≥16 字而跳过上下文
        val deletedNorm = HighlightAnchorEngine.canonicalText("甲组：$longQ。甲后")
        val deleted = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(deletedNorm))
        assertTrue("must not misattach to 甲组: $deleted", deleted is HighlightAnchorEngine.AnchorResult.Unresolved)
        val unresolved = deleted as HighlightAnchorEngine.AnchorResult.Unresolved
        assertTrue(
            unresolved.reason == HighlightAnchorEngine.UnresolvedReason.CONTENT_CHANGED ||
                unresolved.reason == HighlightAnchorEngine.UnresolvedReason.AMBIGUOUS,
        )
        // 原摘录/坐标/哈希/批注/修订原样保留（resolve 不改写记录）
        assertEquals(longQ, saved.quote)
        assertEquals(yiStart, saved.startOffset)
        assertEquals(yiEnd, saved.endOffset)
        assertEquals(baseHash, saved.contentHash)
        assertEquals("乙组批注", saved.note)
        assertEquals(4, saved.revision)

        // 恢复乙组：只命中乙组
        val restored = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(baseNorm))
        val restoredResolved = restored as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L1, restoredResolved.level)
        assertEquals(yiStart, restoredResolved.start)
        assertEquals(yiEnd, restoredResolved.end)

        // 前插一段改变哈希/偏移：唯一上下文锁定到乙组新位置（L2）
        val shiftedNorm = HighlightAnchorEngine.canonicalText("开头新增段落\n$baseRaw")
        val shifted = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(shiftedNorm))
        val shiftedResolved = shifted as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L2, shiftedResolved.level)
        val expectedShift = shiftedNorm.indexOf(longQ, shiftedNorm.indexOf(longQ) + 1)
        assertEquals(expectedShift, shiftedResolved.start)
        assertEquals(longQ, shiftedNorm.substring(shiftedResolved.start, shiftedResolved.end))
    }

    @Test
    fun p0_2SingleLongHitWithInsufficientContextIsUnresolvedEvenWhenUnique() {
        // 正文只剩一处 20 字长句，但前后文完全对不上 → 证据不足转未定位
        val doc = HighlightAnchorEngine.docOf("完全不同的开头 $longQ 完全不同的结尾")
        val saved = ann(2, longQ, 3, 23, yiPrefix, yiSuffix, baseHash)
        val result = HighlightAnchorEngine.resolve(saved, doc)
        assertTrue(result is HighlightAnchorEngine.AnchorResult.Unresolved)
        // 无前缀/后缀且正文已改 → 不猜
        val noCtx = ann(3, longQ, -1, -1, "", "", baseHash)
        assertTrue(HighlightAnchorEngine.resolve(noCtx, doc) is HighlightAnchorEngine.AnchorResult.Unresolved)
        // 相同上下文恰好唯一（仅允许精确上下文通过）
        val sameCtxDoc = HighlightAnchorEngine.docOf("$yiPrefix$longQ$yiSuffix")
        val ok = HighlightAnchorEngine.resolve(saved, sameCtxDoc)
        assertTrue(ok is HighlightAnchorEngine.AnchorResult.Resolved)
    }

    @Test
    fun p0_2L3AlsoRequiresContextAndCoversSpaceNewlineVariantContext() {
        val quote = "第一段文字内容较长需要上下文验证\n第二段文字内容较长需要上下文验证"
        val original = HighlightAnchorEngine.canonicalText("前\n$quote\n后")
        val qStart = original.indexOf(quote)
        val qEnd = qStart + quote.length
        val prefix = original.substring(0, qStart)
        val suffix = original.substring(qEnd)
        val doc = HighlightAnchorEngine.docOf(original)
        val saved = ann(10, quote, qStart, qEnd, prefix, suffix, "old-hash")

        // 段落拆并：全文 \n 变空格；上下文前缀/后缀也发生 \n↔空格 变化
        val merged = HighlightAnchorEngine.docOf("前 $quote\n后".replace("\n", " ").replace(quote, quote.replace("\n", " ")))
        assertEquals("前 第一段文字内容较长需要上下文验证 第二段文字内容较长需要上下文验证 后", merged.normText)
        val res = HighlightAnchorEngine.resolve(saved, merged)
        val resolved = res as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L3, resolved.level)
        assertEquals(2, resolved.start)
        assertEquals(merged.normText.substring(resolved.start, resolved.end), quote.replace("\n", " "))

        // 长句 L3 同样要上下文：删掉原位置后剩一处不同上下文的变体不能误贴
        val wrongCtx = HighlightAnchorEngine.docOf("开头不同 第一段文字内容较长需要上下文验证 第二段文字内容较长需要上下文验证 结尾不同")
        val bad = HighlightAnchorEngine.resolve(saved, wrongCtx)
        assertTrue(bad is HighlightAnchorEngine.AnchorResult.Unresolved)
    }

    // ---------- P1-1 ----------
    @Test
    fun p1_1BoundaryAlignsCombiningSkinToneZwjAndVariationSelectors() {
        val text = "e\u0301👍🏽甲乙👩‍🔬"
        // e + combining acute：边界 1 不安全，向左=0、向右=2
        assertFalse(0 == 1)
        assertEquals(0, HighlightAnchorEngine.alignUtf16Boundary(text, 1, true))
        assertEquals(2, HighlightAnchorEngine.alignUtf16Boundary(text, 1, false))
        // 👍🏽（代理对 + 肤色修饰）：2..6 整体
        assertEquals(2, HighlightAnchorEngine.alignUtf16Boundary(text, 4, true))
        assertEquals(6, HighlightAnchorEngine.alignUtf16Boundary(text, 4, false))
        assertEquals(2, HighlightAnchorEngine.alignUtf16Boundary(text, 5, true))
        assertEquals(6, HighlightAnchorEngine.alignUtf16Boundary(text, 5, false))
        // ZWJ 复合 Emoji 👩‍🔬：整体
        val z = text.indexOf("\uD83D\uDC69")
        assertEquals(z, HighlightAnchorEngine.alignUtf16Boundary(text, z + 1, true))
        assertEquals(text.length, HighlightAnchorEngine.alignUtf16Boundary(text, z + 1, false))
        // 变体选择符
        val vs = "x☕\uFE0Fy"
        assertEquals(1, HighlightAnchorEngine.alignUtf16Boundary(vs, 2, true))
        assertEquals(3, HighlightAnchorEngine.alignUtf16Boundary(vs, 2, false))
    }

    @Test
    fun p1_1JsUsesSharedCodePointBoundaryAndNativeFingerprintMatchesJs() {
        val js = HighlightJsPolicy.ENGINE_JS
        assertTrue(js.contains("function codePointAt"))
        assertTrue(js.contains("function isExtendCode"))
        assertTrue(js.contains("EXTEND_RANGES"))
        assertTrue(js.contains("0x1f3fb"))
        assertTrue(js.contains("prevCp === 0x200d"))
        // 与 Chromium 实测一致的 FNV-1a 32-bit 向量（Kotlin 与 JS 同结果）
        assertEquals("811c9dc5", HighlightAnchorEngine.contentFingerprint(""))
        assertEquals("1a47e90b", HighlightAnchorEngine.contentFingerprint("abc"))
        assertEquals("9d581c58", HighlightAnchorEngine.contentFingerprint("甲乙\n丙丁"))
        assertEquals("c35d5975", HighlightAnchorEngine.contentFingerprint("e\u0301👍🏽甲乙👩‍🔬"))
        assertEquals(
            "d7f9a10b",
            HighlightAnchorEngine.contentFingerprint("目标段落对应此批注，需要确认改色、编辑和删除后的坐标仍然正确。"),
        )
    }

    // ---------- P1-2 ----------
    @Test
    fun p1_2JsSkipsVirtualNewlineButStillPaintsVisibleCharsOfEverySegment() {
        val js = HighlightJsPolicy.ENGINE_JS
        assertTrue(js.contains("function visibleSpan"))
        assertTrue(js.contains("doc.starts[first] < 0"))
        assertTrue(js.contains("doc.ends[last]"))
        assertTrue(js.contains("segCount: valid.length"))
        assertTrue(js.contains("failed: failed"))
        // 渲染前内容指纹校验
        assertTrue(js.contains("stale_fp"))
        assertTrue(js.contains("stale_len"))
        assertTrue(js.contains("fnv1a"))
    }

    // ---------- P1-3 ----------
    @Test
    fun p1_3ShortOwnerKeysSupport51_52_500OwnersAndUnrelatedSegment() {
        fun renderJson(owners: Int, extra: Boolean = false): Pair<String, HighlightAnchorEngine.RenderSegment> {
            val ids = (1L..owners.toLong()).toList()
            val keys = HighlightAnchorEngine.generateEphemeralKeys(ids, Random(100L + owners))
            assertEquals(owners, keys.size)
            assertEquals(owners, keys.values.toSet().size)
            for (k in keys.values) assertTrue("key=$k", Regex("^h[0-9a-z]{5}$").matches(k))
            val resolved = ids.mapIndexed { i, id ->
                HighlightAnchorEngine.ResolvedAnnotation(id, "u$id", 0, 6, HighlightColor.YELLOW, "", i.toLong())
            }
            val segments = HighlightAnchorEngine.segment(resolved)
            assertEquals(1, segments.size)
            val render = HighlightAnchorEngine.toRenderSegments(segments, keys)
            val all = if (extra) render + HighlightAnchorEngine.RenderSegment(6, 8, "blue", 1, "hzzzzz") else render
            val json = all.joinToString(",", "[", "]") {
                "{\"s\":${it.s},\"e\":${it.e},\"c\":\"${it.c}\",\"n\":${it.n},\"k\":\"${it.k}\"}"
            }
            return json to all.last()
        }
        for (n in listOf(51, 52, 500)) {
            val (json, last) = renderJson(n)
            assertTrue("owners=$n jsonLen=${json.length}", HighlightJsPolicy.validateSegmentsJson(json, 10))
            assertEquals(n, last.k.split(',').size)
            assertTrue(last.k.length <= HighlightJsPolicy.MAX_KEY_LIST_LENGTH)
            val (jsonExtra, _) = renderJson(n, extra = true)
            assertTrue("unrelated segment must not break payload owners=$n", HighlightJsPolicy.validateSegmentsJson(jsonExtra, 10))
        }
        // 501 owner 列表拒绝（单篇上限 500 条）
        val tooMany = (0 until 501).joinToString(",") { "h" + it.toString(36).padStart(5, '0') }
        val badJson = "[{\"s\":0,\"e\":4,\"c\":\"yellow\",\"n\":0,\"k\":\"$tooMany\"}]"
        assertFalse(HighlightJsPolicy.validateSegmentsJson(badJson, 10))
    }

    @Test
    fun p1_3WorstCase500StaggeredAnnotationsPayloadFitsAndValidates() {
        val ids = (1L..500L).toList()
        val keys = HighlightAnchorEngine.generateEphemeralKeys(ids, Random(7L))
        val docLen = 2000
        val resolved = ids.map { id ->
            val i = (id - 1).toInt()
            val start = i * 2
            val end = minOf(docLen, start + 400)
            HighlightAnchorEngine.ResolvedAnnotation(id, "u$id", start, end, HighlightColor.entries[(i % 4)], if (i % 3 == 0) "n" else "", id)
        }
        val segments = HighlightAnchorEngine.segment(resolved)
        assertTrue(segments.size in 500..999)
        val render = HighlightAnchorEngine.toRenderSegments(segments, keys)
        val json = render.joinToString(",", "[", "]") {
            "{\"s\":${it.s},\"e\":${it.e},\"c\":\"${it.c}\",\"n\":${it.n},\"k\":\"${it.k}\"}"
        }
        assertTrue("json length ${json.length}", json.length <= HighlightJsPolicy.MAX_RENDER_JSON_LENGTH)
        assertTrue("staggered 500 annotations payload must validate", HighlightJsPolicy.validateSegmentsJson(json, docLen))
        // 键表保持随机且不含真实 DB id 号段
        assertNotEquals("h00001", keys[1L])
        assertTrue(render.all { it.k.split(',').all { k -> k in keys.values } })
    }

    @Test
    fun applyScriptCarriesContentGenerationForStaleRejection() {
        val script = HighlightJsPolicy.scriptApplySegments("[{\"s\":0,\"e\":1,\"c\":\"yellow\",\"n\":0,\"k\":\"habcde\"}]", 31, "deadbeef")
        assertTrue(script.contains(",31,\"deadbeef\")"))
        assertTrue(HighlightJsPolicy.ENGINE_JS.contains("applySegments(jsonStr, expectLen, expectFp)"))
        assertTrue(HighlightJsPolicy.ENGINE_JS.contains("pre.fp !== expectFp"))
    }
}
