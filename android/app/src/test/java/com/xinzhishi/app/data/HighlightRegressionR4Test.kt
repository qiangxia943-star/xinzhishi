package com.xinzhishi.app.data

import com.xinzhishi.app.data.HighlightAnchorEngine as Engine
import com.xinzhishi.app.data.HighlightAnchorEngine.AnchorResult.Resolved
import com.xinzhishi.app.data.HighlightAnchorEngine.MatchLevel
import org.junit.Assert.*
import org.junit.Test

class HighlightRegressionR4Test {
    private val q = "本研究采用相同条件重复检测并记录实验结果"
    private val lead = "组：按照统一标准对同一批次样品进行三次独立检测，最终检测结果为："
    private val tail = "。详见附表。"

    private fun anchor(text: String, quote: String, start: Int = text.lastIndexOf(quote)): ArticleAnnotation {
        val end = start + quote.length
        return ArticleAnnotation(
            1, "a", 7, quote, text.take(start).substringAfterLast('\n').takeLast(32),
            text.drop(end).substringBefore('\n').take(32), start, end, text.take(start).count { it == '\n' },
            Engine.contentHash(text), 1, "blue", "乙组批注", 4, 1, 1,
        )
    }

    private fun rejectAndRestore(text: String, a: ArticleAnnotation, changed: String) {
        val saved = a.copy()
        val rows = listOf(a)
        for (old in listOf(null, text, changed)) {
            val r = Engine.resolveAll(rows, Engine.docOf(changed), previousNorm = old)
            assertEquals("$changed / $old", 1, r.unresolvedCount)
            assertTrue(r.located.isEmpty() && r.segments.isEmpty())
            assertTrue(Engine.generateEphemeralKeys(r.located.map { it.id }).isEmpty())
            val status = ExportResolutionPolicy.fromAnchorResults(rows, r.results)
            assertEquals(ExportAnnotationStatus.UNRESOLVED,
                ExportContentBuilder.annotationsForExport(rows, ExportOptions(includeAnnotations = true), status).single().status)
        }
        assertEquals(Resolved(a.startOffset, a.endOffset, MatchLevel.L1), Engine.resolve(a, Engine.docOf(text)))
        assertEquals(saved, a)
    }

    @Test fun exactR3AndBreakSamples() {
        assertEquals(32, lead.length)
        for (space in listOf(false, true)) {
            val quote = if (space) q.replace("条件", "条件 ") else q
            val first = "甲$lead$quote$tail"
            val text = "$first\n乙$lead$quote$tail"
            val a = anchor(text, quote)
            assertEquals(if (space) 94 else 93, a.startOffset)
            assertEquals(if (space) 115 else 113, a.endOffset)
            rejectAndRestore(text, a, first.replace(' ', '\n'))
        }
    }

    @Test fun commonWindowBothDirectionsAndLabels() {
        for (size in listOf(11, 12, 13, 15, 31, 32, 40)) for (left in listOf(true, false))
            for (labels in listOf("甲乙", "乙甲")) for (quote in listOf(q, q.replace("条件", "条件 "))) {
                val common = "同".repeat(size)
                fun line(label: Char) = if (left) "$label$common$quote$tail" else "前言：$quote$common$label"
                val text = line(labels.first()) + "\n" + line(labels.last())
                rejectAndRestore(text, anchor(text, quote), line(labels.first()).replace(' ', '\n'))
            }
    }

    @Test fun legacyCrossParagraphWindowCannotPolluteScoring() {
        val text = "甲组：$q$tail\n乙组：$q$tail\n丙组：$q$tail"
        val a = anchor(text, q, text.indexOf(q, text.indexOf('乙')))
        val legacy = a.copy(prefix = text.take(a.startOffset).takeLast(32), suffix = text.drop(a.endOffset).take(32))
        val changed = text.replaceFirst("附表", "表一").replace("丙组", "丁组")
        for (row in listOf(a, legacy)) {
            assertEquals(Resolved(a.startOffset, a.endOffset, MatchLevel.L1), Engine.resolve(row, Engine.docOf(changed)))
        }
    }

    @Test fun matchingSnapshotRejectsEvenSameOffsetDuplicateButForeignSnapshotIgnored() {
        val line = "说明：$q$tail"
        val text = "$line\n$line"
        val a = anchor(text, q, text.indexOf(q))
        assertEquals(1, Engine.resolveAll(listOf(a), Engine.docOf(line), previousNorm = text).unresolvedCount)
        assertEquals(1, Engine.resolveAll(listOf(a), Engine.docOf(line), previousNorm = "$text\n其他").located.size)
    }

    @Test fun uniqueLongPassageAcceptsVerifiedPrependAndMinorEdit() {
        val line = "首$lead$q$lead 尾"
        val a = anchor(line, q)
        val ad = "前插广告\n"
        val shifted = Engine.resolve(a, Engine.docOf(ad + line)) as Resolved
        assertEquals(a.startOffset + ad.length, shifted.start)
        assertEquals(MatchLevel.L2, shifted.level)
        assertEquals(MatchLevel.L1, (Engine.resolve(a, Engine.docOf(line.replace("尾", "末"))) as Resolved).level)
        val original = "无关段\n$line"
        val changed = "更长的无关段\n$line"
        val restored = Engine.resolveAll(listOf(anchor(original, q)), Engine.docOf(changed), previousNorm = original)
        assertEquals(changed.indexOf(q), restored.located.single().start)
    }

    @Test fun sameEpochSameNumericIdCannotRecolorAnotherArticleOrUuid() {
        val a = anchor("段$q", q)
        val color = HighlightColor.GREEN
        val green = a.copy(color = color.key)
        assertTrue(HighlightWriteGate.matchesOptimistic(green, a, color))
        assertTrue(HighlightWriteGate.isCallbackCurrent(4, 4, a.articleId, a.articleId))
        assertFalse(HighlightWriteGate.isCallbackCurrent(4, 4, a.articleId, 99))
        assertFalse(HighlightWriteGate.isCallbackCurrent(4, 5, a.articleId, a.articleId))
        for (other in listOf(green.copy(articleId = 99), green.copy(uuid = "b"),
            green.copy(articleId = 99, uuid = "b"), green.copy(revision = 5), a)) {
            assertFalse(HighlightWriteGate.matchesOptimistic(other, a, color))
        }
    }
}
