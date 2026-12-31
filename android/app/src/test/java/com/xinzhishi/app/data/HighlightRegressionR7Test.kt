package com.xinzhishi.app.data

import com.xinzhishi.app.data.HighlightAnchorEngine as Engine
import com.xinzhishi.app.data.HighlightAnchorEngine.AnchorResult
import com.xinzhishi.app.data.HighlightAnchorEngine.MatchLevel
import org.junit.Assert.*
import org.junit.Test

class HighlightRegressionR7Test {
    private val sample = "为保证结果可靠，按照统一标准对同一批次样品进行三次独立检测，最终的检测结果如下："
    private val quote = "本研究采用相同条件重复检测并记录实验结果"
    private val quotes = listOf(quote, quote.replace("条件", "条件 "))
    private val tail = "。详见附表。"
    private val sizes = listOf(11, 12, 13, 15, 31, 32, 40)

    private fun anchor(text: String, q: String, from: Int = 0): ArticleAnnotation {
        val s = text.indexOf(q, from)
        val e = s + q.length
        val (p, t) = Engine.extractContext(text, s, e)
        return ArticleAnnotation(1, "target", 9070, q, p, t, s, e, text.take(s).count { it == '\n' },
            Engine.contentHash(text), 1, "blue", "乙组批注", 1, 1, 1)
    }

    private fun reject(a: ArticleAnnotation, base: String, changed: String, old: String?) {
        val rows = listOf(a)
        val doc = Engine.docOf(changed)
        val r = Engine.resolveAll(rows, doc, previousNorm = old)
        assertTrue("$a -> $changed", r.results[a.uuid] is AnchorResult.Unresolved)
        assertEquals(1, r.unresolvedCount)
        assertTrue(r.located.isEmpty() && r.segments.isEmpty())
        val keys = Engine.generateEphemeralKeys(r.located.map { it.id })
        assertTrue(keys.isEmpty() && Engine.toRenderSegments(r.segments, keys).isEmpty())
        assertTrue(SnapshotRetentionPolicy.preserve(a.contentHash, doc.contentHash, rows, r.unresolvedCount))
        val statuses = ExportResolutionPolicy.fromAnchorResults(rows, r.results)
        assertEquals(ExportAnnotationStatus.UNRESOLVED,
            ExportContentBuilder.annotationsForExport(rows, ExportOptions(includeAnnotations = true), statuses).single().status)
        val back = Engine.resolveAll(rows, Engine.docOf(base), previousNorm = old)
        assertEquals(AnchorResult.Resolved(a.startOffset, a.endOffset, MatchLevel.L1), back.results[a.uuid])
        assertEquals(a.startOffset, back.located.single().start)
    }

    private fun matrix(mirror: Boolean) {
        var count = 0
        for (sep in listOf("</p><p>", "<br>")) for (q in quotes) {
            fun canonical(rows: List<String>): String {
                val html = rows.joinToString("") { "<p>" + it.replace("\n", sep) + "</p>" }
                val safe = ArticleSnapshotSanitizer.sanitize(html, "R7", "fixture")!!
                return ArticleSnapshotSanitizer.canonicalTextFromSnapshotHtml(safe)!!
            }
            for (n in sizes) for (kind in if (n == 15) 0..2 else 0..0) {
                fun group(label: String, size: Int, end: String): String {
                    val prefix = sample.takeLast(size)
                    return if (mirror) end.reversed() + q + prefix.reversed() + "\n$label"
                        else "$label\n$prefix$q$end"
                }
                val jia = group("甲组", if (kind == 1) 13 else n, if (kind == 0) tail.dropLast(1) else tail)
                val rest = listOf(jia) + if (kind == 2) emptyList() else listOf(group("丙组", 10, tail))
                val base = canonical(listOf(group("乙组", n, tail)) + rest)
                val changed = canonical(listOf(jia.replace(" ", "<br>")) + rest.drop(1))
                val a = anchor(base, q)
                if (n == 15) assertTrue(if (mirror) a.suffix.startsWith(sample.takeLast(15).reversed() + "\n乙组") else a.prefix.startsWith("乙组\n"))
                for (old in listOf(null, base, changed)) {
                    reject(a, base, changed, old)
                    count++
                }
                // 同段旧锚没有邻行字段，匹配旧文也必须识别较短竞争段。
                reject(a.copy(prefix = a.prefix.substringAfterLast('\n'), suffix = a.suffix.substringBefore('\n')),
                    base, changed, base)
            }
        }
        assertEquals(108, count)
    }

    @Test fun shorterCompetitorsAndDetachedHeadings() = matrix(false)
    @Test fun shorterCompetitorsAndDetachedFooters() = matrix(true)

    @Test fun onlyTitleChangesAndNoCompetingQuote() {
        for (q in quotes) for (mirror in listOf(false, true)) {
            val line = sample.takeLast(15) + q + tail
            val base = if (mirror) "$line\n乙组" else "乙组\n$line"
            val changed = base.replace("乙组", "甲组")
            for (old in listOf(null, base, changed)) reject(anchor(base, q), base, changed, old)
        }
    }

    @Test fun captureNeverSplitsClustersAndKeepsBothLineBreaks() {
        for (cluster in listOf("😀", "e\u0301", "👩‍🔬", "👍🏽")) {
            val left = "文".repeat(28) + "\n乙组"
            val right = "甲组\n" + "文".repeat(28)
            val a = anchor(cluster + left + quote + right + cluster, quote)
            assertEquals(left, a.prefix)
            assertEquals(right, a.suffix)
        }
    }

    @Test fun unrelatedEditsKeepSameTargetBothOrders() {
        var count = 0
        for (n in sizes) for (layout in if (n < 32) listOf("p") else listOf("p", "br", "inline"))
            for (order in listOf("乙甲", "甲乙")) for (q in quotes) {
                val lines = (if (layout == "inline") order else order + "丙").map {
                    val lead = sample.takeLast(if (it == '丙') 10 else n)
                    "${it}组" + (if (layout == "inline") "：" else "\n") + lead + q + tail
                }
                val base = lines.joinToString("\n")
                val changed = lines.joinToString("\n") { if (it.startsWith("甲")) it.replace("附表", "表一") else it }
                val a = anchor(base, q, base.indexOf('乙'))
                for (old in listOf(null, base, changed)) {
                    val r = Engine.resolveAll(listOf(a), Engine.docOf(changed), previousNorm = old)
                    assertEquals("$a -> $changed", AnchorResult.Resolved(a.startOffset, a.endOffset, MatchLevel.L1), r.results[a.uuid])
                    count++
                }
            }
        assertEquals(132, count)
    }

    @Test fun prependAndReorderKeepDistinctParagraphs() {
        val q = "共同引文"
        val short = "甲前 $q 甲后\n乙前 $q 乙后\n丙前 $q 丙后"
        val long = "乙" + sample.takeLast(32) + q + tail
        for ((base, ad) in listOf(short to "开头新增段落\n", long to "前插广告\n")) {
            val a = anchor(base, q, base.indexOf('乙'))
            val changed = ad + base
            for (old in listOf(null, base, changed)) {
                val r = Engine.resolveAll(listOf(a), Engine.docOf(changed), previousNorm = old)
                assertEquals(AnchorResult.Resolved(a.startOffset + ad.length, a.endOffset + ad.length, MatchLevel.L2), r.results[a.uuid])
            }
        }
        for (value in quotes) {
            val rows = listOf("甲", "乙").map { "${it}组：" + sample.takeLast(12) + value + tail }
            val base = rows.joinToString("\n")
            val a = anchor(base, value, base.indexOf('乙'))
            for (changed in listOf(rows.reversed().joinToString("\n"), rows[0] + "\n" + rows[1].replace(' ', '\n'))) {
                for (old in listOf(null, base, changed)) {
                    val r = Engine.resolveAll(listOf(a), Engine.docOf(changed), previousNorm = old)
                    assertEquals(changed.indexOf('乙') + 15, r.located.single().start)
                }
            }
        }
    }
}
