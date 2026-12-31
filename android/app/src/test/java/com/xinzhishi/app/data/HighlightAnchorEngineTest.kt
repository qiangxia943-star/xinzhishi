package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class HighlightAnchorEngineTest {
    private fun ann(
        id: Long,
        quote: String,
        start: Int,
        end: Int,
        prefix: String = "",
        suffix: String = "",
        hash: String = "",
        rule: Int = 1,
        color: String = "yellow",
        note: String = "",
        createdAt: Long = id,
    ) = ArticleAnnotation(
        id = id,
        uuid = "u-$id",
        articleId = 1,
        quote = quote,
        prefix = prefix,
        suffix = suffix,
        startOffset = start,
        endOffset = end,
        blockIndex = 0,
        contentHash = hash,
        textRuleVersion = rule,
        color = color,
        note = note,
        revision = 1,
        createdAt = createdAt,
        updatedAt = createdAt,
    )

    @Test
    fun canonicalTextV1FollowsWhitespaceZeroWidthAndZwjRules() {
        val raw = "  甲\u00A0\u3000乙\t\t丙\r\n丁 \u200B\uFEFF\u200D👨\u200D👩\u200D👧\uFE0F  \n\n  \n戊   "
        val expected = "甲 乙 丙\n丁 \u200D👨\u200D👩\u200D👧\uFE0F\n戊"
        assertEquals(expected, HighlightAnchorEngine.canonicalText(raw))
        // ZWJ / ZWNJ / 变体选择符必须保留，仅删 ZWSP/BOM
        assertEquals("A\u200CB\u200DC\uFE0F", HighlightAnchorEngine.canonicalText("A\u200B\u200CB\uFEFF\u200DC\uFE0F"))
        assertEquals("a\nb\nc", HighlightAnchorEngine.canonicalText(" a \n\n b \n\n\n c "))
        assertEquals("", HighlightAnchorEngine.canonicalText(" \u200B\uFEFF\n \t "))
    }

    @Test
    fun contentHashUsesSha256First16BytesLowerHex() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223", HighlightAnchorEngine.contentHash("abc"))
        assertEquals("84d89877f0d4041efb6bf91a16f0248f", HighlightAnchorEngine.contentHash("0123456789"))
        assertEquals(32, HighlightAnchorEngine.contentHash("中文内容").length)
        assertEquals(HighlightAnchorEngine.contentHash("相同"), HighlightAnchorEngine.docOf("相同").contentHash)
    }

    @Test
    fun utf16BoundaryAlignsSurrogateCombiningZwjAndVariationSelector() {
        val emoji = "A👨\u200D👩\u200D👧B"
        // 在代理对中间切分：向左扩到字符起点、向右扩到代理对之后
        val splitPair = emoji.indexOf("👨") + 1
        assertEquals(1, HighlightAnchorEngine.alignUtf16Boundary(emoji, splitPair, true))
        assertFalse(Character.isHighSurrogate(emoji[HighlightAnchorEngine.alignUtf16Boundary(emoji, splitPair, true) - 1]))
        // 在 ZWJ 序列内部切分：整体向两侧对齐
        val inZwj = emoji.indexOf('\u200D') + 1
        val left = HighlightAnchorEngine.alignUtf16Boundary(emoji, inZwj, true)
        val right = HighlightAnchorEngine.alignUtf16Boundary(emoji, inZwj, false)
        assertEquals(1, left)
        assertTrue(right >= emoji.indexOf("👧") + 2)
        // 组合附加符 e + U+0301 不得拆开
        val combining = "xe\u0301y"
        assertEquals(1, HighlightAnchorEngine.alignUtf16Boundary(combining, 2, true))
        assertEquals(3, HighlightAnchorEngine.alignUtf16Boundary(combining, 2, false))
        // 变体选择符不得与基字符分离
        val vs = "x☕\uFE0Fy"
        assertEquals(1, HighlightAnchorEngine.alignUtf16Boundary(vs, 2, true))
        assertEquals(3, HighlightAnchorEngine.alignUtf16Boundary(vs, 2, false))
        // 已是安全边界则原样返回
        assertEquals(0, HighlightAnchorEngine.alignUtf16Boundary("abc", 0, true))
        assertEquals(1, HighlightAnchorEngine.alignUtf16Boundary("abc", 1, true))
        assertEquals(3, HighlightAnchorEngine.alignUtf16Boundary("abc", 3, false))
    }

    private val f2Quote = "共同引文"
    private val f2BaseRaw = "甲前 共同引文 甲后\n乙前 共同引文 乙后\n丙前 共同引文 丙后"
    private val f2Base = HighlightAnchorEngine.canonicalText(f2BaseRaw)
    private val f2Hash = HighlightAnchorEngine.contentHash(f2Base)
    private val f2SecondStart = f2Base.indexOf(f2Quote, f2Base.indexOf(f2Quote) + 1)
    private val f2SecondEnd = f2SecondStart + f2Quote.length
    private val f2Prefix = f2Base.substring(maxOf(0, f2SecondStart - 32), f2SecondStart)
    private val f2Suffix = f2Base.substring(f2SecondEnd, minOf(f2Base.length, f2SecondEnd + 32))

    private fun f2Annotation(hash: String = f2Hash, prefix: String = f2Prefix, suffix: String = f2Suffix) =
        ann(1, f2Quote, f2SecondStart, f2SecondEnd, prefix, suffix, hash)

    @Test
    fun l1RequiresExactQuoteAndRecheckContextWhenHashDiffers() {
        val a = f2Annotation()
        val doc = HighlightAnchorEngine.docOf(f2Base)
        val r = HighlightAnchorEngine.resolve(a, doc)
        assertTrue(r is HighlightAnchorEngine.AnchorResult.Resolved)
        r as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(f2SecondStart, r.start)
        assertEquals(HighlightAnchorEngine.MatchLevel.L1, r.level)

        // 同偏移文本不符 → 绝不 L1
        val wrong = ann(2, "不存在的摘录", f2SecondStart, f2SecondEnd, f2Prefix, f2Suffix, f2Hash)
        val wrongResult = HighlightAnchorEngine.resolve(wrong, doc)
        assertTrue(
            wrongResult is HighlightAnchorEngine.AnchorResult.Unresolved ||
                (wrongResult as HighlightAnchorEngine.AnchorResult.Resolved).level != HighlightAnchorEngine.MatchLevel.L1,
        )

        // 内容哈希不同但上下文复核通过 → L1
        val changedHash = f2Annotation(hash = "00000000000000000000000000000000")
        val l1 = HighlightAnchorEngine.resolve(changedHash, doc) as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L1, l1.level)
        assertEquals(f2SecondStart, l1.start)

        // 内容哈希不同、上下文皆空且同文多处 → 不直通 L1，L2 零证据不猜 → AMBIGUOUS
        val noCtx = f2Annotation(hash = "00000000000000000000000000000000", prefix = "", suffix = "")
        val noCtxRes = HighlightAnchorEngine.resolve(noCtx, doc) as HighlightAnchorEngine.AnchorResult.Unresolved
        assertEquals(HighlightAnchorEngine.UnresolvedReason.AMBIGUOUS, noCtxRes.reason)

        // 内容哈希不同、上下文皆空：即使全文唯一也不得直通（证据不足转未定位，长句同样适用）
        val uniqueDoc = HighlightAnchorEngine.docOf("甲前 共同引文 甲后")
        val uniqueStart = uniqueDoc.normText.indexOf(f2Quote)
        val uniqueAnn = ann(
            3, f2Quote, uniqueStart, uniqueStart + f2Quote.length,
            prefix = "", suffix = "", hash = "00000000000000000000000000000000",
        )
        val noCtxUnique = HighlightAnchorEngine.resolve(uniqueAnn, uniqueDoc) as HighlightAnchorEngine.AnchorResult.Unresolved
        assertEquals(HighlightAnchorEngine.UnresolvedReason.CONTENT_CHANGED, noCtxUnique.reason)

        // 内容哈希不同且上下文完全不匹配：同文多处零证据 → AMBIGUOUS
        val badCtx = f2Annotation(hash = "00000000000000000000000000000000", prefix = "XXXXXX", suffix = "YYYYYY")
        val unresolved = HighlightAnchorEngine.resolve(badCtx, doc) as HighlightAnchorEngine.AnchorResult.Unresolved
        assertEquals(HighlightAnchorEngine.UnresolvedReason.AMBIGUOUS, unresolved.reason)
    }

    @Test
    fun f2VariantsResolveUniqueSecondOccurrenceAndRejectAmbiguityWithoutWrongAttach() {
        val a = f2Annotation()
        // 1) 开头插入段落：唯一锁定到乙段新位置
        val prepended = "开头新增段落\n" + f2Base
        val prependDoc = HighlightAnchorEngine.docOf(HighlightAnchorEngine.canonicalText(prepended))
        val prependRes = HighlightAnchorEngine.resolve(a, prependDoc) as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals("开头新增段落\n".length + f2SecondStart, prependRes.start)
        assertEquals(f2Quote, prependDoc.normText.substring(prependRes.start, prependRes.end))

        // 2) 按行拆并节点不改变规范正文：同一规范文本保持同一命中
        val splitCanonical = HighlightAnchorEngine.canonicalText(
            "甲前 共同引文 甲后\n乙前  共同引文  乙后\n丙前 共同引文 丙后",
        )
        assertEquals(f2Base, splitCanonical)
        val splitRes = HighlightAnchorEngine.resolve(a, HighlightAnchorEngine.docOf(splitCanonical))
        assertEquals(f2SecondStart, (splitRes as HighlightAnchorEngine.AnchorResult.Resolved).start)

        // 3) 删除乙段：甲乙丙同文，剩余甲/丙证据并列 → 零误贴
        val deleted = f2Base.replace("乙前 共同引文 乙后\n", "")
        val delDoc = HighlightAnchorEngine.docOf(HighlightAnchorEngine.canonicalText(deleted))
        val delRes = HighlightAnchorEngine.resolve(a, delDoc)
        assertEquals(
            HighlightAnchorEngine.UnresolvedReason.AMBIGUOUS,
            (delRes as HighlightAnchorEngine.AnchorResult.Unresolved).reason,
        )

        // 4) 复制完整乙段及其上下文：两候选证据完全相同 → 并列不猜、位置距离不打破并列
        // 复制完整乙段及其上下文（原位置仍保留）：两处证据完全并列，L1 唯一性复核不通过 → AMBIGUOUS
        val duplicateText = f2Base + "\n" + f2Prefix + f2Quote + f2Suffix
        val dupDoc = HighlightAnchorEngine.docOf(HighlightAnchorEngine.canonicalText(duplicateText))
        val dupRes = HighlightAnchorEngine.resolve(a, dupDoc)
        assertEquals(
            HighlightAnchorEngine.UnresolvedReason.AMBIGUOUS,
            (dupRes as HighlightAnchorEngine.AnchorResult.Unresolved).reason,
        )

        // 5) 还原原版：自动重新精确回贴，且仅一处
        val restored = HighlightAnchorEngine.resolve(a, HighlightAnchorEngine.docOf(f2Base))
        val rr = restored as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(f2SecondStart, rr.start)
        assertEquals(HighlightAnchorEngine.MatchLevel.L1, rr.level)
    }

    @Test
    fun l2ShortQuoteRequiresContextAndMultipleHitTieIsAmbiguous() {
        val docText = "前缀 短词 甲 短词 乙 短词 丙 后缀"
        val doc = HighlightAnchorEngine.docOf(docText)
        // 多处同文且无任何上下文（prefix/suffix 为空）→ AMBIGUOUS
        val noCtx = ann(1, "短词", -1, -1, "", "", "hash-old")
        assertEquals(
            HighlightAnchorEngine.UnresolvedReason.AMBIGUOUS,
            (HighlightAnchorEngine.resolve(noCtx, doc) as HighlightAnchorEngine.AnchorResult.Unresolved).reason,
        )
        // 多处同文，选中中间一个并提供足够上下文 → 唯一 L2
        val mid = docText.indexOf("短词", docText.indexOf("短词") + 1)
        val prefix = docText.substring(maxOf(0, mid - 8), mid)
        val suffix = docText.substring(mid + 2, minOf(docText.length, mid + 10))
        val middle = ann(2, "短词", -1, -1, prefix, suffix, "hash-old")
        val resolved = HighlightAnchorEngine.resolve(middle, doc) as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(mid, resolved.start)
        assertEquals(HighlightAnchorEngine.MatchLevel.L2, resolved.level)

        // 单处短文本但上下文不匹配：删除原位置后不得误贴到别处
        val singleDoc = HighlightAnchorEngine.docOf("完全不同的 短词 结尾")
        val strict = ann(3, "短词", 99, 101, "原上下文甲乙丙丁", "原后缀", "hash-old")
        val result = HighlightAnchorEngine.resolve(strict, singleDoc)
        assertTrue(result is HighlightAnchorEngine.AnchorResult.Unresolved)
        assertEquals(
            HighlightAnchorEngine.UnresolvedReason.CONTENT_CHANGED,
            (result as HighlightAnchorEngine.AnchorResult.Unresolved).reason,
        )
    }

    @Test
    fun l3AllowsOnlyNewlineSpaceVariantsWithSameUniquenessGate() {
        val quoteWithNewline = "第一段\n第二段"
        val mergedDocText = "开头说明 " + "第一段 第二段" + " 结尾说明"
        val mergedDoc = HighlightAnchorEngine.docOf(mergedDocText)
        val a = ann(
            1, quoteWithNewline, -1, -1,
            prefix = "开头说明 ", suffix = " 结尾说明", hash = "old-hash",
        )
        val res = HighlightAnchorEngine.resolve(a, mergedDoc) as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L3, res.level)
        assertEquals(mergedDocText.indexOf("第一段"), res.start)
        assertEquals("第一段 第二段", mergedDoc.normText.substring(res.start, res.end))

        // 反向：原文是单空格，当前正文段落拆分为换行
        val splitDocText = "开头说明 第一段\n第二段 结尾说明"
        val splitDoc = HighlightAnchorEngine.docOf(splitDocText)
        val b = ann(
            2, "第一段 第二段", -1, -1,
            prefix = "开头说明 ", suffix = " 结尾说明", hash = "old-hash",
        )
        val rev = HighlightAnchorEngine.resolve(b, splitDoc) as HighlightAnchorEngine.AnchorResult.Resolved
        assertEquals(HighlightAnchorEngine.MatchLevel.L3, rev.level)
        assertEquals("第一段\n第二段", splitDoc.normText.substring(rev.start, rev.end))

        // L3 不放松歧义门槛：两处相同上下文 → AMBIGUOUS
        val ambiguous = "开头说明 第一段 第二段 结尾说明\n开头说明 第一段 第二段 结尾说明"
        val ambRes = HighlightAnchorEngine.resolve(a, HighlightAnchorEngine.docOf(ambiguous))
        assertEquals(
            HighlightAnchorEngine.UnresolvedReason.AMBIGUOUS,
            (ambRes as HighlightAnchorEngine.AnchorResult.Unresolved).reason,
        )
    }

    @Test
    fun h3OverlapSegmentsFollowStableOrderAndDeleteIndependently() {
        fun r(id: Long, start: Int, end: Int, color: HighlightColor, note: String = "", createdAt: Long = id) =
            HighlightAnchorEngine.ResolvedAnnotation(id, "u$id", start, end, color, note, createdAt)
        val a = r(1, 1, 5, HighlightColor.YELLOW, "A批注")
        val b = r(2, 3, 7, HighlightColor.BLUE)
        val c = r(3, 7, 9, HighlightColor.YELLOW)
        val d = r(4, 4, 5, HighlightColor.PINK)
        val segments = HighlightAnchorEngine.segment(listOf(a, b, c, d))
        assertEquals(
            listOf(1 to 3, 3 to 4, 4 to 5, 5 to 7, 7 to 9),
            segments.map { it.start to it.end },
        )
        assertEquals(
            listOf(listOf(1L), listOf(1L, 2L), listOf(1L, 2L, 4L), listOf(2L), listOf(3L)),
            segments.map { it.ownerIds },
        )
        assertEquals(
            listOf(
                HighlightColor.YELLOW, HighlightColor.BLUE, HighlightColor.PINK,
                HighlightColor.BLUE, HighlightColor.YELLOW,
            ),
            segments.map { it.displayColor },
        )
        assertEquals(listOf(true, true, true, false, false), segments.map { it.hasNote })
        assertEquals(4, listOf(a, b, c, d).map { it.id }.distinct().size)

        // 删 B 后 [3,4) 回显 A 颜色、[5,7) 无色；A/D/C 完整
        val withoutB = HighlightAnchorEngine.segment(listOf(a, c, d))
        assertEquals(listOf(1 to 4, 4 to 5, 7 to 9), withoutB.map { it.start to it.end })
        assertEquals(
            listOf(listOf(1L), listOf(1L, 4L), listOf(3L)),
            withoutB.map { it.ownerIds },
        )
        assertEquals(
            listOf(HighlightColor.YELLOW, HighlightColor.PINK, HighlightColor.YELLOW),
            withoutB.map { it.displayColor },
        )
        // 再删 A 后只剩 D/C；全删为空
        val withoutA = HighlightAnchorEngine.segment(listOf(c, d))
        assertEquals(listOf(4 to 5, 7 to 9), withoutA.map { it.start to it.end })
        assertEquals(listOf(listOf(4L), listOf(3L)), withoutA.map { it.ownerIds })
        assertTrue(HighlightAnchorEngine.segment(emptyList()).isEmpty())
        // 同色相邻不串批注 / 跨节点包含只按坐标归属
        val adj = HighlightAnchorEngine.segment(
            listOf(
                r(10, 0, 3, HighlightColor.YELLOW, "n1", 10),
                r(11, 3, 6, HighlightColor.YELLOW, "", 11),
            ),
        )
        assertEquals(listOf(0 to 3, 3 to 6), adj.map { it.start to it.end })
        assertEquals(listOf(listOf(10L), listOf(11L)), adj.map { it.ownerIds })
        assertEquals(listOf(true, false), adj.map { it.hasNote })
    }

    @Test
    fun randomizedSegmentOwnershipMatchesPerCharacterLogicalSetsFor2000Edits() {
        data class Rec(val id: Long, val start: Int, val end: Int, val color: HighlightColor, val note: String, val createdAt: Long)
        val rng = Random(20261230L)
        val records = LinkedHashMap<Long, Rec>()
        var nextId = 1L
        val colors = HighlightColor.entries
        repeat(2000) { iter ->
            when (rng.nextInt(10)) {
                in 0..6 -> {
                    if (records.size < 80) {
                        val s = rng.nextInt(20)
                        val e = s + 1 + rng.nextInt(20 - s)
                        val id = nextId++
                        records[id] = Rec(
                            id = id,
                            start = s,
                            end = e,
                            color = colors[rng.nextInt(colors.size)],
                            note = if (rng.nextBoolean()) "n$id" else "",
                            createdAt = id * 10L,
                        )
                    }
                }
                in 7..8 -> {
                    if (records.isNotEmpty()) {
                        val key = records.keys.elementAt(rng.nextInt(records.size))
                        val old = records.getValue(key)
                        records[key] = old.copy(
                            color = colors[rng.nextInt(colors.size)],
                            note = if (rng.nextBoolean()) "m$key" else "",
                        )
                    }
                }
                else -> {
                    if (records.isNotEmpty()) {
                        val key = records.keys.elementAt(rng.nextInt(records.size))
                        records.remove(key)
                    }
                }
            }
            val resolved = records.values.map { r ->
                HighlightAnchorEngine.ResolvedAnnotation(r.id, "u${r.id}", r.start, r.end, r.color, r.note, r.createdAt)
            }
            val segments = HighlightAnchorEngine.segment(resolved)
            // 独立期望：逐字符计算所属逻辑 ID 集合与显示属性
            val segByChar = arrayOfNulls<HighlightAnchorEngine.AtomicSegment>(20)
            for (seg in segments) {
                assertTrue("invalid segment iter=$iter", seg.start in 0..19 && seg.end in 1..20 && seg.start < seg.end)
                for (c in seg.start until seg.end) {
                    assertTrue("overlap segment iter=$iter char=$c", segByChar[c] == null)
                    segByChar[c] = seg
                }
            }
            for (c in 0 until 20) {
                val owners = records.values
                    .filter { c >= it.start && c < it.end }
                    .sortedWith(compareBy<Rec> { it.createdAt }.thenBy { it.id })
                val seg = segByChar[c]
                if (owners.isEmpty()) {
                    assertTrue("ghost segment iter=$iter char=$c", seg == null)
                } else {
                    assertTrue("missing segment iter=$iter char=$c", seg != null)
                    assertEquals("owner ids iter=$iter char=$c", owners.map { it.id }, seg!!.ownerIds)
                    assertEquals("display color iter=$iter char=$c", owners.last().color, seg.displayColor)
                    assertEquals("hasNote iter=$iter char=$c", owners.any { it.note.isNotBlank() }, seg.hasNote)
                }
            }
        }
    }

    @Test
    fun ephemeralKeysAndRenderSegmentsNeverExposeDbIdsOrSensitiveText() {
        val ids = listOf(11L, 22L, 33L)
        val keys = HighlightAnchorEngine.generateEphemeralKeys(ids, Random(7L))
        assertEquals(ids.size, keys.size)
        assertEquals(ids.size, keys.values.toSet().size)
        for (key in keys.values) {
            assertTrue("key=$key", Regex("^h[0-9a-z]{5}$").matches(key))
            assertFalse(key in setOf("11", "22", "33"))
        }
        val segments = HighlightAnchorEngine.segment(
            listOf(
                HighlightAnchorEngine.ResolvedAnnotation(11, "uuid-11", 0, 5, HighlightColor.YELLOW, "私密批注A", 1),
                HighlightAnchorEngine.ResolvedAnnotation(22, "uuid-22", 3, 8, HighlightColor.BLUE, "", 2),
            ),
        )
        val render = HighlightAnchorEngine.toRenderSegments(segments, keys)
        assertEquals(3, render.size)
        val joined = render.joinToString("|") { "${it.s},${it.e},${it.c},${it.n},${it.k}" }
        assertFalse(joined.contains("私密批注"))
        assertFalse(joined.contains("uuid-"))
        assertFalse(joined.contains(",11"))
        assertTrue(render.all { it.c in HighlightColor.KEYS && it.n in 0..1 })
        // 每个原子段键列表均为临时键
        val keySet = keys.values.toSet()
        assertTrue(render.all { seg -> seg.k.split(",").all { it in keySet } })
    }

    @Test
    fun displayAndExportSortingPlaceLocatedFirstByPositionThenCreated() {
        val a = ann(1, "a", 50, 60, createdAt = 30)
        val b = ann(2, "b", 10, 20, createdAt = 20)
        val c = ann(3, "c", 10, 20, createdAt = 10)
        val unresolved = ann(4, "x", -1, -1, createdAt = 1)
        val results = mapOf(
            a.uuid to HighlightAnchorEngine.AnchorResult.Resolved(50, 60, HighlightAnchorEngine.MatchLevel.L1),
            b.uuid to HighlightAnchorEngine.AnchorResult.Resolved(12, 22, HighlightAnchorEngine.MatchLevel.L2),
            c.uuid to HighlightAnchorEngine.AnchorResult.Resolved(10, 20, HighlightAnchorEngine.MatchLevel.L2),
            unresolved.uuid to HighlightAnchorEngine.AnchorResult.Unresolved(HighlightAnchorEngine.UnresolvedReason.AMBIGUOUS),
        )
        val display = HighlightAnchorEngine.sortForDisplay(listOf(a, b, c, unresolved), results)
        assertEquals(listOf(3L, 2L, 1L, 4L), display.map { it.id })
        val exported = HighlightAnchorEngine.sortForExport(listOf(a, unresolved, b, c))
        assertEquals(listOf(3L, 2L, 1L, 4L), exported.map { it.id })
        // 未定位总是排最后按 createdAt；导出只用存储锚点（双 -1 视为未定位）
        val anotherUnresolved = ann(5, "y", 5, 5, createdAt = 0)
        assertEquals(
            listOf(3L, 2L, 1L, 5L, 4L),
            HighlightAnchorEngine.sortForExport(listOf(a, unresolved, anotherUnresolved, b, c)).map { it.id },
        )
        assertNotEquals(a.id, b.id)
    }
}
