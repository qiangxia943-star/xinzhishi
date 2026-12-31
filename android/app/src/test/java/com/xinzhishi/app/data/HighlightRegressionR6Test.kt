package com.xinzhishi.app.data

import com.xinzhishi.app.data.HighlightAnchorEngine as Engine
import com.xinzhishi.app.data.HighlightAnchorEngine.AnchorResult
import com.xinzhishi.app.data.HighlightAnchorEngine.UnresolvedReason.CONTENT_CHANGED
import com.xinzhishi.app.data.HighlightAnchorEngine.MatchLevel
import org.junit.Assert.*
import org.junit.Test

class HighlightRegressionR6Test {
    private val q = "本研究采用相同条件重复检测并记录实验结果"
    private val lead = "按照统一标准对同一批次样品进行三次独立检测，最终的检测结果如下："
    private val tail = "。详见附表。"

    private fun selected(text: String, quote: String, start: Int = text.indexOf(quote)): ArticleAnnotation {
        val end = start + quote.length
        return ArticleAnnotation(
            1, "target", 9070, quote, text.take(start).substringAfterLast('\n').takeLast(32),
            text.drop(end).substringBefore('\n').take(32), start, end, text.take(start).count { it == '\n' },
            Engine.contentHash(text), 1, "blue", "乙组批注", 4, 1, 1,
        )
    }

    private val quotes = listOf(q, q.replace("条件", "条件 "))
    private fun prefix(n: Int) = ("为保证结果可靠，" + lead).takeLast(n)

    private fun verify(original: String, changed: String, a: ArticleAnnotation, old: String?) {
        val rows = listOf(a)
        val saved = a.copy()
        val doc = Engine.docOf(changed)
        val r = Engine.resolveAll(rows, doc, previousNorm = old)
        assertEquals("$original -> $changed", AnchorResult.Unresolved(CONTENT_CHANGED), r.results[a.uuid])
        assertEquals(1, r.unresolvedCount)
        assertTrue(r.located.isEmpty() && r.segments.isEmpty())
        val keys = Engine.generateEphemeralKeys(r.located.map { it.id })
        assertTrue(keys.isEmpty() && Engine.toRenderSegments(r.segments, keys).isEmpty())
        val statuses = ExportResolutionPolicy.fromAnchorResults(rows, r.results)
        assertEquals(ExportAnnotationStatus.UNRESOLVED,
            ExportContentBuilder.annotationsForExport(rows, ExportOptions(includeAnnotations = true), statuses).single().status)
        assertTrue(SnapshotRetentionPolicy.preserve(a.contentHash, doc.contentHash, rows, r.unresolvedCount))
        val back = Engine.resolveAll(rows, Engine.docOf(original), previousNorm = old)
        assertEquals(AnchorResult.Resolved(a.startOffset, a.endOffset, MatchLevel.L1), back.results[a.uuid])
        assertEquals(a.startOffset, back.located.single().start)
        assertEquals(saved, a)
    }

    private fun groupMatrix(separator: String, lengths: List<Int>) {
        assertEquals(32, lead.length)
        for (n in lengths) for (quote in quotes) {
            val full = prefix(n) + quote + tail
            val last = lead.takeLast(10) + quote + tail
            fun canonical(html: String): String {
                val safe = ArticleSnapshotSanitizer.sanitize(html, "R6", "fixture")!!
                return ArticleSnapshotSanitizer.canonicalTextFromSnapshotHtml(safe)!!
            }
            fun group(label: String, body: String) = "<p>$label$separator$body</p>"
            val original = canonical(group("乙组", full) + group("甲组", full) + group("丙组", last))
            val changed = canonical(group("甲组", full.replace(" ", "<br>")) + group("丙组", last))
            val a = selected(original, quote)
            assertEquals(n + 3, a.startOffset)
            assertEquals(1, a.blockIndex)
            assertEquals(minOf(32, n), a.prefix.length)
            for (old in listOf(null, original, changed)) verify(original, changed, a, old)
        }
    }

    @Test fun paragraphHeadingsAndShorterCompetitor() = groupMatrix("</p><p>", listOf(32, 40))
    @Test fun brHeadingsAndShorterCompetitor() = groupMatrix("<br>", listOf(32, 40))
    @Test fun unsaturatedPrefixesAndShorterCompetitor() = groupMatrix("</p><p>", listOf(11, 12, 13, 15, 31))

    @Test fun fullWindowAtLineBoundaryCannotProveIdentity() {
        for (quote in quotes) {
            val body = lead + quote + tail
            val original = "乙组：$body\n甲组\n$body"
            val changed = "甲组\n" + body.replace(' ', '\n')
            val a = selected(original, quote)
            assertEquals(0, a.blockIndex)
            assertEquals(35, a.startOffset)
            for (old in listOf(null, original, changed)) verify(original, changed, a, old)
        }
    }

    @Test fun mirroredSuffixAtLineBoundaryCannotProveIdentity() {
        for (quote in quotes) {
            val body = "前言：$quote$lead"
            val original = "$body：乙组\n$body\n甲组"
            val changed = body.replace(' ', '\n') + "\n甲组"
            for (old in listOf(null, original, changed)) verify(original, changed, selected(original, quote), old)
        }
    }

    @Test fun matchingWholeNeighborhoodRepeatedInOldDocumentStillRejected() {
        val group = "组别\n$lead$q$tail\n附录"
        val original = "$group\n$group"
        verify(original, group, selected(original, q), original)
    }

    @Test fun intactTargetSurvivesVerifiedSiblingEditInEitherOrder() {
        for (n in listOf(32, 40)) for (quote in quotes) for (first in listOf(true, false)) {
            val body = prefix(n) + quote + tail
            val target = "乙组\n$body"
            val other = "甲组\n$body"
            val third = "丙组\n" + lead.takeLast(10) + quote + tail
            val original = if (first) "$target\n$other\n$third" else "$other\n$target\n$third"
            val a = selected(original, quote, original.indexOf(quote, original.indexOf("乙组")))
            val changed = original.replace(other, other.replace("附表", "表一"))
            for (old in listOf(null, original, changed)) {
                val r = Engine.resolveAll(listOf(a), Engine.docOf(changed), previousNorm = old)
                assertEquals(AnchorResult.Resolved(a.startOffset, a.endOffset, MatchLevel.L1), r.results[a.uuid])
            }
        }
    }
}
