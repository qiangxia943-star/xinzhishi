package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GPT 第二轮独立复验阻断项回归：
 * - P0-2 重复长句公共尾句误贴 / L2 提前返回忽略上下文吻合的 L3 变体（三反例 + 甲乙对调 + 长组名）
 * - P1-1 旧锚重定位拆组合符/肤色/ZWJ（UTF-16 安全边界复核）
 * - P1-2 纯虚拟换行原子段双方同一规则排除
 * - P0-1 MutationObserver 外部改文失效 / 同次扫描选区版本 / 跳转点击版本核对（JS 契约）
 */
class HighlightRegressionR2Test {
    private fun annotation(
        id: Long,
        quote: String,
        start: Int,
        end: Int,
        prefix: String,
        suffix: String,
        hash: String,
        rule: Int = 1,
        color: String = "blue",
        note: String = "",
        revision: Int = 1,
        createdAt: Long = id,
    ) = ArticleAnnotation(
        id = id, uuid = "uuid-$id", articleId = 1, quote = quote, prefix = prefix, suffix = suffix,
        startOffset = start, endOffset = end, blockIndex = 0, contentHash = hash, textRuleVersion = rule,
        color = color, note = note, revision = revision, createdAt = createdAt, updatedAt = createdAt,
    )

    private fun anchorFrom(
        norm: String,
        start: Int,
        end: Int,
        id: Long = 1,
        hash: String = HighlightAnchorEngine.contentHash(norm),
        rule: Int = 1,
        note: String = "",
    ): ArticleAnnotation {
        val ps = HighlightAnchorEngine.alignUtf16Boundary(norm, maxOf(0, start - 32), expandLeft = false)
        val se = HighlightAnchorEngine.alignUtf16Boundary(norm, minOf(norm.length, end + 32), expandLeft = true)
        return annotation(
            id = id,
            quote = norm.substring(start, end),
            start = start,
            end = end,
            prefix = norm.substring(ps, start),
            suffix = norm.substring(end, se),
            hash = hash,
            rule = rule,
            note = note,
        )
    }

    // ---------- P0-2 ----------
    private val q = "本研究采用相同条件重复检测并记录实验结果"
    private val qSpaced = "本研究采用相同条件 重复检测并记录实验结果"

    private fun runP0_2GroupPermutation(firstLabel: String, secondLabel: String) {
        // 反例 1：甲组/乙组同文同尾句，删乙组 → 绝不能 L2 误贴到甲组
        val baseRaw = "${firstLabel}：$q。详见附表。\n${secondLabel}：$q。详见附表。"
        val baseNorm = HighlightAnchorEngine.canonicalText(baseRaw)
        val firstStart = baseNorm.indexOf(q)
        val secondStart = baseNorm.indexOf(q, firstStart + 1)
        assertEquals(firstStart + q.length + 6 + 1 + 3, secondStart)
        val saved = anchorFrom(baseNorm, secondStart, secondStart + q.length, id = 7, note = "乙组批注")
        val baseHash = saved.contentHash
        val baseResolved = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(baseNorm))
        val baseOk = baseResolved as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L1, baseOk.level)
        assertEquals(secondStart, baseOk.start)

        val deletedNorm = HighlightAnchorEngine.canonicalText("${firstLabel}：$q。详见附表。")
        val deleted = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(deletedNorm))
        assertTrue("delete second must not misattach: $deleted", deleted is HighlightAnchorEngine.AnchorResult.Unresolved)
        // 原锚点/批注/修订保持不动
        assertEquals(q, saved.quote)
        assertEquals(secondStart, saved.startOffset)
        assertEquals(secondStart + q.length, saved.endOffset)
        assertEquals(baseHash, saved.contentHash)
        assertEquals("乙组批注", saved.note)
        assertEquals(1, saved.revision)
        // 恢复后只命中第二组（L1 原位置）
        val restored = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(baseNorm))
        val restoredOk = restored as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L1, restoredOk.level)
        assertEquals(secondStart, restoredOk.start)

        // 反例 2：Q 内插空格，原选第二组；删第二组且第一组空格换行 → 不得 L3 误贴第一组
        val base2Raw = "${firstLabel}：$qSpaced。详见附表。\n${secondLabel}：$qSpaced。详见附表。"
        val base2Norm = HighlightAnchorEngine.canonicalText(base2Raw)
        val first2 = base2Norm.indexOf(qSpaced)
        val second2 = base2Norm.indexOf(qSpaced, first2 + 1)
        val saved2 = anchorFrom(base2Norm, second2, second2 + qSpaced.length, id = 8)
        val qSpacedNl = qSpaced.replace(' ', '\n')
        val deletedVariantNorm = HighlightAnchorEngine.canonicalText("${firstLabel}：$qSpacedNl。详见附表。")
        val deletedVariant = HighlightAnchorEngine.resolve(saved2, HighlightAnchorEngine.docOf(deletedVariantNorm))
        assertTrue(
            "delete second + first space->newline must not L3 misattach: $deletedVariant",
            deletedVariant is HighlightAnchorEngine.AnchorResult.Unresolved,
        )

        // 反例 3：保留两组，仅第二组空格换行 → 必须联合比较命中第二组 L3，而不是 L2 提前返回命中第一组
        val variantNorm = HighlightAnchorEngine.canonicalText(
            "${firstLabel}：$qSpaced。详见附表。\n${secondLabel}：$qSpacedNl。详见附表。",
        )
        val expectedStart = variantNorm.indexOf(qSpacedNl)
        val variantRes = HighlightAnchorEngine.resolve(saved2, HighlightAnchorEngine.docOf(variantNorm))
        assertTrue("must resolve to variant second group: $variantRes", variantRes is HighlightAnchorEngine.AnchorResult.Resolved)
        val variantOk = variantRes as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L3, variantOk.level)
        assertEquals(expectedStart, variantOk.start)
        assertEquals(expectedStart + qSpacedNl.length, variantOk.end)
        assertEquals(qSpacedNl, variantNorm.substring(variantOk.start, variantOk.end))
        assertNotEquals(first2, variantOk.start)
    }

    @Test
    fun p0_2ThreeCounterexamplesAndSwappedGroupsNeverMisattachToTemplateTail() {
        runP0_2GroupPermutation("甲组", "乙组")
        runP0_2GroupPermutation("乙组", "甲组")
    }

    @Test
    fun p0_2SelectFirstGroupDeleteItOrSwapStillNeverUsesSharedTail() {
        // 选第一组（甲组），删除甲组后仅剩乙组同文同尾句：前缀“甲组：/乙组：”冲突必须拒绝
        val baseRaw = "甲组：$q。详见附表。\n乙组：$q。详见附表。"
        val baseNorm = HighlightAnchorEngine.canonicalText(baseRaw)
        val firstStart = baseNorm.indexOf(q)
        val saved = anchorFrom(baseNorm, firstStart, firstStart + q.length, id = 9)
        val onlySecond = HighlightAnchorEngine.canonicalText("乙组：$q。详见附表。")
        val res = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(onlySecond))
        assertTrue("delete first group must not attach to second: $res", res is HighlightAnchorEngine.AnchorResult.Unresolved)
        // 恢复原版 → 仅第一组 L1
        val back = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(baseNorm)) as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L1, back.level)
        assertEquals(firstStart, back.start)
    }

    @Test
    fun p0_2LongSharedGroupLabelSuffixIsNotEnoughIdentityContext() {
        // 组名更长（公共尾缀“组样本名称：”=6 字符）也不能靠公共尾句凑分
        val baseNorm = HighlightAnchorEngine.canonicalText(
            "甲组样本名称：$q。详见附表。\n乙组样本名称：$q。详见附表。",
        )
        val secondStart = baseNorm.indexOf(q, baseNorm.indexOf(q) + 1)
        val saved = anchorFrom(baseNorm, secondStart, secondStart + q.length, id = 10)
        val onlyFirst = HighlightAnchorEngine.canonicalText("甲组样本名称：$q。详见附表。")
        val res = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(onlyFirst))
        assertTrue("shared 6-char label suffix must be rejected: $res", res is HighlightAnchorEngine.AnchorResult.Unresolved)
    }

    @Test
    fun p0_2ExactHitWithConflictingPrefixLosesToContextMatchingVariant() {
        // 精确候选（第一组，前缀冲突）与变体候选（第二组，上下文完全吻合）联合比较：变体胜出
        val baseNorm = HighlightAnchorEngine.canonicalText(
            "甲组：$qSpaced。详见附表。\n乙组：$qSpaced。详见附表。",
        )
        val secondStart = baseNorm.indexOf(qSpaced, baseNorm.indexOf(qSpaced) + 1)
        val saved = anchorFrom(baseNorm, secondStart, secondStart + qSpaced.length, id = 11)
        val qNl = qSpaced.replace(' ', '\n')
        val docText = HighlightAnchorEngine.canonicalText(
            "甲组：$qSpaced。详见附表。\n乙组：$qNl。详见附表。",
        )
        val res = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(docText)) as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L3, res.level)
        assertEquals(docText.indexOf(qNl), res.start)
    }

    // ---------- P1-1 ----------
    @Test
    fun p1_1OldAnchorRelocationNeverSplitsCombiningMark() {
        val base = "正文前缀一二三e原文。"
        val s = base.indexOf('e')
        assertEquals(7, s)
        val saved = anchorFrom(base, s, s + 1, id = 20)
        val changed = "正文前缀一二三e\u0301原文。"
        val res = HighlightAnchorEngine.resolve(saved, HighlightAnchorEngine.docOf(changed))
        assertTrue("adding U+0301 after e must turn unresolved: $res", res is HighlightAnchorEngine.AnchorResult.Unresolved)
        // 即便旧锚点哈希与当前正文相同（历史脏锚点），L1 也必须先过安全边界复核
        val legacy = anchorFrom(changed, s, s + 1, id = 21)
        val legacyRes = HighlightAnchorEngine.resolve(legacy, HighlightAnchorEngine.docOf(changed))
        assertTrue("legacy unsafe anchor must be unresolved: $legacyRes", legacyRes is HighlightAnchorEngine.AnchorResult.Unresolved)
        // 完整组合序列本身可安全命中
        val combined = anchorFrom(changed, s, s + 2, id = 22)
        val ok = HighlightAnchorEngine.resolve(combined, HighlightAnchorEngine.docOf(changed)) as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L1, ok.level)
        assertEquals("e\u0301", changed.substring(ok.start, ok.end))
    }

    @Test
    fun p1_1OldAnchorRelocationNeverSplitsSkinToneOrZwjEmoji() {
        // 肤色修饰符
        val skinBase = "正文👍🏽后"
        val thumb = skinBase.indexOf("👍")
        val skinAnchor = anchorFrom(skinBase, thumb, thumb + 2, id = 23)
        val skinRes = HighlightAnchorEngine.resolve(skinAnchor, HighlightAnchorEngine.docOf(skinBase))
        assertTrue("must not split 👍🏽: $skinRes", skinRes is HighlightAnchorEngine.AnchorResult.Unresolved)
        val skinFull = anchorFrom(skinBase, thumb, thumb + 4, id = 24)
        val skinOk = HighlightAnchorEngine.resolve(skinFull, HighlightAnchorEngine.docOf(skinBase)) as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals("👍🏽", skinBase.substring(skinOk.start, skinOk.end))

        // ZWJ 复合 Emoji
        val zwjBase = "正文👩\u200D🔬后"
        val woman = zwjBase.indexOf("👩")
        val zwjAnchor = anchorFrom(zwjBase, woman, woman + 2, id = 25)
        val zwjRes = HighlightAnchorEngine.resolve(zwjAnchor, HighlightAnchorEngine.docOf(zwjBase))
        assertTrue("must not split 👩\u200D🔬: $zwjRes", zwjRes is HighlightAnchorEngine.AnchorResult.Unresolved)
        val zwjFull = anchorFrom(zwjBase, woman, woman + 5, id = 26)
        val zwjOk = HighlightAnchorEngine.resolve(zwjFull, HighlightAnchorEngine.docOf(zwjBase)) as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals("👩\u200D🔬", zwjBase.substring(zwjOk.start, zwjOk.end))
    }

    @Test
    fun p1_1ResolveAllDefensivelyDropsUnsafeBoundaryResolvedRanges() {
        // 模拟一个手工构造的旧锚点：直接 resolve 得到 Resolved 也必须被 resolveAll 兜底转未定位
        val norm = "xe\u0301y"
        val ann = annotation(30, "e", 1, 2, "x", "\u0301y", HighlightAnchorEngine.contentHash(norm))
        val snapshot = HighlightAnchorEngine.resolveAll(listOf(ann), HighlightAnchorEngine.docOf(norm))
        assertTrue(snapshot.results[ann.uuid] is HighlightAnchorEngine.AnchorResult.Unresolved)
        assertTrue(snapshot.located.isEmpty())
    }

    // ---------- P1-2 ----------
    @Test
    fun p1_2PureVirtualNewlineAtomicSegmentIsExcludedAndVisibleOwnersKept() {
        val norm = "甲乙\n丙丁"
        val resolved = listOf(
            HighlightAnchorEngine.ResolvedAnnotation(1, "u1", 0, 5, HighlightColor.YELLOW, "", 1),
            HighlightAnchorEngine.ResolvedAnnotation(2, "u2", 0, 2, HighlightColor.BLUE, "", 2),
            HighlightAnchorEngine.ResolvedAnnotation(3, "u3", 3, 5, HighlightColor.GREEN, "", 3),
        )
        val segments = HighlightAnchorEngine.segment(resolved, norm)
        assertEquals(listOf(0 to 2, 3 to 5), segments.map { it.start to it.end })
        assertEquals(listOf(listOf(1L, 2L), listOf(1L, 3L)), segments.map { it.ownerIds })
        // 通过 resolveAll 走真实恢复路径同样不产生 [2,3) 纯虚拟段
        val anns = listOf(
            anchorFrom(norm, 0, 5, id = 1),
            anchorFrom(norm, 0, 2, id = 2),
            anchorFrom(norm, 3, 5, id = 3),
        )
        val snapshot = HighlightAnchorEngine.resolveAll(anns, HighlightAnchorEngine.docOf(norm))
        assertEquals(3, snapshot.located.size)
        assertEquals(listOf(0 to 2, 3 to 5), snapshot.segments.map { it.start to it.end })
        assertEquals(listOf(listOf(1L, 2L), listOf(1L, 3L)), snapshot.segments.map { it.ownerIds })
        // 无 normText 的旧调用保持兼容（仍按端点切分）
        assertEquals(3, HighlightAnchorEngine.segment(resolved).size)
    }

    // ---------- P0-1 JS 契约 ----------
    @Test
    fun p0_1EngineUsesSelfRenderFlagAndExternalMutationInvalidation() {
        val js = HighlightJsPolicy.ENGINE_JS
        assertTrue(js.contains("_selfRender"))
        assertTrue(js.contains("function beginSelfRender()"))
        assertTrue(js.contains("function endSelfRender()"))
        assertTrue(js.contains("function invalidateMarks()"))
        assertTrue(js.contains("_observer.takeRecords()"))
        assertTrue(js.contains("if (_selfRender > 0) return;"))
        assertTrue(js.contains("invalidateMarks();"))
        assertTrue(js.contains("_appliedFp"))
        assertTrue(js.contains("_appliedLen"))
        // 不再盲目忽略 mark 内部外部改动，也不再 3 秒后自动停表
        assertFalse(js.contains("isOwnMarkMutation"))
        assertFalse(js.contains("_obsDeadline"))
        assertTrue(js.contains("_observer.observe(root, { childList: true, subtree: true, characterData: true })"))
    }

    @Test
    fun p0_1CaptureSelectionReturnsTextRangeAndBodyVersionInSameScan() {
        val js = HighlightJsPolicy.ENGINE_JS
        val start = js.indexOf("function captureSelection()")
        val end = js.indexOf("function unwrapMarks()")
        assertTrue(start in 0 until end)
        val body = js.substring(start, end)
        assertTrue(body.contains("var doc = buildDoc();"))
        assertTrue(body.contains("docLen: doc.norm.length"))
        assertTrue(body.contains("fp: doc.fp"))
        assertTrue(body.contains("normText: doc.norm"))
        assertTrue(body.contains("text: out.text"))
        assertTrue(body.contains("normStart: out.normStart"))
        assertTrue(body.contains("normEnd: out.normEnd"))
    }

    @Test
    fun p0_1ScrollClickAndDocVersionRequireCurrentAppliedFingerprint() {
        val js = HighlightJsPolicy.ENGINE_JS
        assertTrue(js.contains("function scrollToKey(keyStr, expectFp)"))
        assertTrue(js.contains("return { ok: false, found: false, stale: true, fp: doc.fp };"))
        assertTrue(js.contains("function docVersion()"))
        assertTrue(js.contains("if (!_appliedFp || doc.fp !== _appliedFp || (_appliedLen > 0 && doc.norm.length !== _appliedLen))"))
        assertTrue(js.contains("fp: _appliedFp"))
        assertTrue(js.contains("docVersion: docVersion"))
        assertTrue(HighlightJsPolicy.scriptScrollToKey("h00001", "deadbeef").contains("\"h00001\",\"deadbeef\""))
        assertEquals("window.__xzsHL.docVersion()", HighlightJsPolicy.scriptDocVersion())
    }

    @Test
    fun p1_2JsSkipsVirtualOnlySegmentsAndRollsBackPartialRender() {
        val js = HighlightJsPolicy.ENGINE_JS
        assertTrue(js.contains("function isVirtualOnlySegment(doc, s, e)"))
        assertTrue(js.contains("skipped++"))
        assertTrue(js.contains("painted: painted"))
        assertTrue(js.contains("skipped: skipped"))
        assertTrue(js.contains("if (failed > 0)"))
        assertTrue(js.contains("try { unwrapMarks(); } catch (e) {}"))
        assertTrue(js.contains("reason: 'partial'"))
        assertTrue(js.contains("isSafeBoundary(doc.norm, seg.s)"))
        assertTrue(js.contains("isSafeBoundary(tn.nodeValue, localStart)"))
        assertTrue(js.contains("isSafeBoundary(tn.nodeValue, localEnd)"))
    }
}
