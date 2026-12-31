package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** P1-8：导出定位状态必须与正文版本绑定；删段→未定位、恢复→已定位、无快照→未核验。 */
class ExportResolutionV331Test {
    private val zone = TimeZone.getTimeZone("Asia/Shanghai")
    private val fixed = 1_766_500_000_000L
    private val url = "https://mp.weixin.qq.com/s/export-location"

    private val originalRaw = "<p>目标句位于这里。其余正文。</p>"
    private val originalNorm = "目标句位于这里。其余正文。"
    private val originalHtml = ArticleSnapshotSanitizer.sanitize(originalRaw, "标题", "来源")!!

    private val quote = "目标句位于这里。"
    private val quoteStart = originalNorm.indexOf(quote)
    private val quoteEnd = quoteStart + quote.length
    private val suffix = originalNorm.substring(quoteEnd)

    private fun annotation(
        id: Long = 1,
        quote: String = this.quote,
        start: Int = quoteStart,
        end: Int = quoteEnd,
        prefix: String = "",
        suffix: String = this.suffix,
        hash: String = HighlightAnchorEngine.contentHash(originalNorm),
        createdAt: Long = 10,
    ) = ArticleAnnotation(
        id = id, uuid = "uuid-$id", articleId = 5, quote = quote, prefix = prefix, suffix = suffix,
        startOffset = start, endOffset = end, blockIndex = 0, contentHash = hash,
        textRuleVersion = 1, color = "yellow", note = "批注$id", revision = 2,
        createdAt = createdAt, updatedAt = createdAt,
    )

    private fun article(): Article = Article(
        id = 5, url = url, title = "导出定位测试", account = "来源号", publishTime = fixed,
        coverPath = null, summary = "笔记", tags = listOf("标签"), folderId = 1, createdAt = fixed,
    )

    @Test
    fun p1_8DeletedSegmentIsUnresolvedRestoredIsLocatedAndMissingSnapshotIsUnknown() {
        val ann = annotation()
        val originalStatus = ExportResolutionPolicy.resolveForArticle(listOf(ann), originalHtml)
        assertEquals(ExportAnnotationStatus.LOCATED, originalStatus[ann.uuid])

        // 删除目标句（同 URL 正文改版）：存储偏移仍合法，但实际已无法定位
        val deletedHtml = ArticleSnapshotSanitizer.sanitize("<p>目标句已被删除。其余正文。</p>", "标题", "来源")!!
        val deletedStatus = ExportResolutionPolicy.resolveForArticle(listOf(ann), deletedHtml)
        assertEquals(ExportAnnotationStatus.UNRESOLVED, deletedStatus[ann.uuid])
        assertTrue(ann.hasStoredRange) // 旧偏移仍 >=0，证明不能再用 hasStoredRange 判断

        // 恢复原文后重新定位
        assertEquals(
            ExportAnnotationStatus.LOCATED,
            ExportResolutionPolicy.resolveForArticle(listOf(ann), originalHtml)[ann.uuid],
        )
        // 没有快照/正文不可用：明确为 UNKNOWN，不冒充已定位
        assertEquals(
            ExportAnnotationStatus.UNKNOWN,
            ExportResolutionPolicy.resolveForArticle(listOf(ann), null)[ann.uuid],
        )
        assertEquals(
            ExportAnnotationStatus.UNKNOWN,
            ExportResolutionPolicy.fromAnchorResults(listOf(ann), null)[ann.uuid],
        )
        assertEquals(
            ExportAnnotationStatus.LOCATED,
            ExportResolutionPolicy.fromAnchorResults(
                listOf(ann),
                mapOf(ann.uuid to HighlightAnchorEngine.AnchorResult.Resolved(0, 8, HighlightAnchorEngine.MatchLevel.L1)),
            )[ann.uuid],
        )
        assertEquals(
            ExportAnnotationStatus.UNRESOLVED,
            ExportResolutionPolicy.fromAnchorResults(
                listOf(ann),
                mapOf(ann.uuid to HighlightAnchorEngine.AnchorResult.Unresolved(HighlightAnchorEngine.UnresolvedReason.CONTENT_CHANGED)),
            )[ann.uuid],
        )
        // 解析不得改写 DB 锚点原值
        assertEquals(quoteStart, ann.startOffset)
        assertEquals(quoteEnd, ann.endOffset)
        assertEquals(HighlightAnchorEngine.contentHash(originalNorm), ann.contentHash)
        assertEquals(2, ann.revision)
    }

    @Test
    fun p1_8LiveResolutionFailureIsExplicitUnknownEvenWhenSnapshotWouldLocate() {
        val ann = annotation()
        // 有旧快照：快照规则会 LOCATED
        assertEquals(
            ExportAnnotationStatus.LOCATED,
            ExportResolutionPolicy.resolveForArticle(listOf(ann), originalHtml)[ann.uuid],
        )
        // 但阅读页实时核验失败（回调返回 null）时，必须显式 UNKNOWN，绝不回退旧快照误标 LOCATED
        val liveNull = ExportResolutionPolicy.unknownFor(listOf(ann))
        assertEquals(ExportAnnotationStatus.UNKNOWN, liveNull[ann.uuid])
        // fromAnchorResults(null) 同样 UNKNOWN
        assertEquals(
            ExportAnnotationStatus.UNKNOWN,
            ExportResolutionPolicy.fromAnchorResults(listOf(ann), null)[ann.uuid],
        )
    }

    @Test
    fun p1_8ExportRendersUnresolvedAndUnknownWithExplicitNotesAndSortsLocatedFirst() {
        val annUnresolved = annotation(id = 1, createdAt = 1)
        val annLocated = annotation(
            id = 2, quote = "其余正文。", start = originalNorm.indexOf("其余正文。"),
            end = originalNorm.length, prefix = "目标句位于这里。", suffix = "",
            createdAt = 5,
        )
        val deletedNorm = "目标句已被删除。其余正文。"
        val deletedHtml = ArticleSnapshotSanitizer.sanitize("<p>$deletedNorm</p>", "标题", "来源")!!
        val resolution = mapOf(
            annUnresolved.uuid to ExportAnnotationStatus.UNRESOLVED,
            annLocated.uuid to ExportAnnotationStatus.LOCATED,
        )
        val options = ExportOptions(includeNotes = true, includeAnnotations = true)
        val content = ExportContentBuilder.article(
            article(), null, options, fixed, zone,
            annotations = listOf(annUnresolved, annLocated),
            annotationResolution = resolution,
        )
        // 已定位在前，未定位在后（即使未定位创建更早）
        assertEquals(listOf(2L, 1L), content.annotations.map { if (it.located) 2L else 1L })
        assertEquals(
            listOf(ExportAnnotationStatus.LOCATED, ExportAnnotationStatus.UNRESOLVED),
            content.annotations.map { it.status },
        )
        val md = ExportMarkdownRenderer.article(content)
        val html = ExportHtmlRenderer.article(content)
        assertTrue(md.contains("位置：原文已变化，暂无法定位"))
        assertTrue(html.contains("位置：原文已变化，暂无法定位"))
        assertFalse(md.contains("未核验"))
        assertFalse(html.contains("未核验"))

        // 无快照场景：UNKNOWN 明确提示，不标成已定位
        val unknownResolution = mapOf(
            annUnresolved.uuid to ExportAnnotationStatus.UNKNOWN,
            annLocated.uuid to ExportAnnotationStatus.UNKNOWN,
        )
        val unknownContent = ExportContentBuilder.article(
            article(), null, options, fixed, zone,
            annotations = listOf(annUnresolved, annLocated),
            annotationResolution = unknownResolution,
        )
        assertTrue(unknownContent.annotations.all { !it.located && it.status == ExportAnnotationStatus.UNKNOWN })
        val unknownMd = ExportMarkdownRenderer.article(unknownContent)
        val unknownHtml = ExportHtmlRenderer.article(unknownContent)
        assertTrue(unknownMd.contains("未核验（缺少可用离线正文）"))
        assertTrue(unknownHtml.contains("未核验（缺少可用离线正文）"))

        // 多选导出同样携带实际定位状态
        val multi = ExportContentBuilder.multi(
            listOf(article()), emptyMap(), options, fixed, zone,
            annotationsByArticle = mapOf(5L to listOf(annUnresolved, annLocated)),
            annotationResolution = resolution,
        )
        assertEquals(
            listOf(ExportAnnotationStatus.LOCATED, ExportAnnotationStatus.UNRESOLVED),
            multi.items[0].annotations.map { it.status },
        )
        val multiMd = ExportMarkdownRenderer.multi(multi)
        val multiHtml = ExportHtmlRenderer.multi(multi)
        assertTrue(multiMd.contains("位置：原文已变化，暂无法定位"))
        assertTrue(multiHtml.contains("位置：原文已变化，暂无法定位"))
        // 无快照的参考文章：多选导出时为 UNKNOWN
        val multiUnknown = ExportContentBuilder.multi(
            listOf(article(), article().copy(id = 6, url = "https://mp.weixin.qq.com/s/other", title = "另一篇")),
            emptyMap(), options, fixed, zone,
            annotationsByArticle = mapOf(5L to listOf(annUnresolved)),
            annotationResolution = mapOf(annUnresolved.uuid to ExportAnnotationStatus.UNKNOWN),
        )
        assertEquals(ExportAnnotationStatus.UNKNOWN, multiUnknown.items[0].annotations[0].status)
        // 新导出状态不污染摘要/笔记/AI 字段
        assertFalse(content.notes!!.contains("目标句位于这里"))
    }
}
