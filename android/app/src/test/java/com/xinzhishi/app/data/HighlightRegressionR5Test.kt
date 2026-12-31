package com.xinzhishi.app.data

import com.xinzhishi.app.data.HighlightAnchorEngine as Engine
import com.xinzhishi.app.data.HighlightAnchorEngine.AnchorResult
import com.xinzhishi.app.data.HighlightAnchorEngine.UnresolvedReason.CONTENT_CHANGED
import com.xinzhishi.app.data.HighlightAnchorEngine.MatchLevel
import org.junit.Assert.*
import org.junit.Test

class HighlightRegressionR5Test {
    private val q = "本研究采用相同条件重复检测并记录实验结果"
    private val lead = "组：按照统一标准对同一批次样品进行三次独立检测，最终检测结果为："
    private val tail = "。详见附表。"

    private fun selected(text: String, quote: String, start: Int = text.indexOf(quote)): ArticleAnnotation {
        val end = start + quote.length
        return ArticleAnnotation(
            1, "target", 9070, quote, text.take(start).substringAfterLast('\n').takeLast(32),
            text.drop(end).substringBefore('\n').take(32), start, end, text.take(start).count { it == '\n' },
            Engine.contentHash(text), 1, "blue", "乙组批注", 4, 1, 1,
        )
    }

    private fun deletionMatrix(third: Boolean) {
        var count = 0
        for (n in listOf(32, 40)) for (prefix in listOf(true, false))
            for (quote in listOf(q, q.replace("条件", "条件 "))) {
                val window = lead + "同".repeat(n - 32)
                fun line(label: String) = if (prefix) "$label$window$quote$tail" else "前言：$quote$window$label"
                val extra = if (third) "\n丙组另行复核：$quote。独立注释。" else ""
                val original = line("乙") + "\n" + line("甲") + extra
                val changed = line("甲").replace(' ', '\n') + extra
                val a = selected(original, quote)
                val saved = a.copy()
                assertEquals(0, a.blockIndex)
                assertEquals(if (prefix) n + 1 else 3, a.startOffset)
                val rows = listOf(a)
                for (prior in listOf(null, original, changed)) {
                    val result = Engine.resolveAll(rows, Engine.docOf(changed), previousNorm = prior)
                    assertEquals(AnchorResult.Unresolved(CONTENT_CHANGED), result.results[a.uuid])
                    assertEquals(1, result.unresolvedCount)
                    assertTrue(result.located.isEmpty() && result.segments.isEmpty())
                    val keys = Engine.generateEphemeralKeys(result.located.map { it.id })
                    assertTrue(keys.isEmpty() && Engine.toRenderSegments(result.segments, keys).isEmpty())
                    val statuses = ExportResolutionPolicy.fromAnchorResults(rows, result.results)
                    val exported = ExportContentBuilder.annotationsForExport(rows, ExportOptions(includeAnnotations = true), statuses)
                    assertEquals(ExportAnnotationStatus.UNRESOLVED, exported.single().status)
                    val restored = Engine.resolveAll(rows, Engine.docOf(original), previousNorm = prior)
                    assertEquals(AnchorResult.Resolved(a.startOffset, a.endOffset, MatchLevel.L1), restored.results[a.uuid])
                    assertEquals(1, restored.located.size)
                    assertEquals(saved, a)
                    count++
                }
            }
        assertEquals(24, count)
    }

    @Test fun firstDeletedTwoParagraphs() = deletionMatrix(false)
    @Test fun firstDeletedUnrelatedThirdHit() = deletionMatrix(true)

    @Test fun duplicateCheckUsesFilteredHitsEvenWithoutTruncation() {
        val line = "说明：$q$tail"
        val rest = "$line\n另一个段落：$q。独立注释。"
        val original = "$line\n$rest"
        val a = selected(original, q)
        val r = Engine.resolveAll(listOf(a), Engine.docOf(rest), previousNorm = original)
        assertEquals(AnchorResult.Unresolved(CONTENT_CHANGED), r.results[a.uuid])
    }

    @Test fun originalDisagreementCannotFallThroughEvenWithoutRepeatedTemplate() {
        val original = "乙$lead$q$tail"
        val a = selected(original, q)
        for (changed in listOf("甲$lead$q$tail", "$lead$q$tail")) {
            val r = Engine.resolveAll(listOf(a), Engine.docOf(changed), previousNorm = original)
            assertEquals(AnchorResult.Unresolved(CONTENT_CHANGED), r.results[a.uuid])
        }
    }

    @Test fun bothSidesTruncatedDoNotAllowSameOffsetTakeover() {
        val first = "乙$lead$q$lead 乙"
        val second = "甲$lead$q$lead 甲"
        val text = "$first\n$second"
        val a = selected(text, q)
        for (old in listOf(null, text, second)) {
            val r = Engine.resolveAll(listOf(a), Engine.docOf(second), previousNorm = old)
            assertEquals(AnchorResult.Unresolved(CONTENT_CHANGED), r.results[a.uuid])
        }
    }

    @Test fun unresolvedProtectsAnyMatchingSnapshot() {
        val a = selected("乙$lead$q$tail", q)
        val rows = listOf(a.copy(uuid = "other", contentHash = "other"), a)
        assertTrue(SnapshotRetentionPolicy.preserve(a.contentHash, "new", rows, 1))
        assertTrue(SnapshotRetentionPolicy.preserve("other", "new", rows, 2))
        assertFalse(SnapshotRetentionPolicy.preserve(a.contentHash, "new", rows, 0))
        assertFalse(SnapshotRetentionPolicy.preserve(null, "new", rows, 1))
        assertFalse(SnapshotRetentionPolicy.preserve("unrelated", "new", rows, 1))
        assertFalse(SnapshotRetentionPolicy.preserve(a.contentHash, a.contentHash, rows, 1))
    }

    @Test fun e02UnrelatedEditAndVerifiedPrepend() {
        for (window in listOf(lead, lead + "同".repeat(8))) for (quote in listOf(q, q.replace("条件", "条件 "))) {
            val text = "甲$window$quote$tail\n乙$window$quote$tail"
            val a = selected(text, quote, text.lastIndexOf(quote))
            val changed = text.replaceFirst("附表", "表一")
            for (prior in listOf(null, text, changed)) {
                val r = Engine.resolveAll(listOf(a), Engine.docOf(changed), previousNorm = prior)
                assertEquals(AnchorResult.Resolved(a.startOffset, a.endOffset, MatchLevel.L1), r.results[a.uuid])
            }
        }
        val quote = "共同引文"
        for (text in listOf("甲前 $quote 甲后\n乙前 $quote 乙后\n丙前 $quote 丙后", "乙$lead$quote$tail")) {
            val a = selected(text, quote, text.indexOf(quote, text.indexOf("乙")))
            for (prior in listOf(null, text)) {
                val ad = if (a.blockIndex == 0) "前插广告\n" else "开头新增段落\n"
                val r = Engine.resolveAll(listOf(a), Engine.docOf(ad + text), previousNorm = prior)
                assertEquals(AnchorResult.Resolved(a.startOffset + ad.length, a.endOffset + ad.length, MatchLevel.L2), r.results[a.uuid])
            }
        }
    }
}
