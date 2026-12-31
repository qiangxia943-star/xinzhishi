package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class ExportAnnotationsTest {
    private val zone = TimeZone.getTimeZone("Asia/Shanghai")
    private val fixed = 1_766_500_000_000L
    private val url = "https://mp.weixin.qq.com/s/annotation-url-sentinel"

    private fun article(id: Long = 5, title: String = "文章标题"): Article = Article(
        id = id,
        url = url,
        title = title,
        account = "来源号",
        publishTime = fixed,
        coverPath = null,
        summary = "个人笔记正文",
        tags = listOf("标签"),
        folderId = 1,
        createdAt = fixed,
        progressPercent = 30,
    )

    private val preview = ReadingAidPreview(
        summary = "AI 摘要",
        keyPoints = listOf("AI 要点"),
    )

    private fun ann(
        id: Long,
        quote: String,
        start: Int,
        end: Int,
        color: String = "yellow",
        note: String = "",
        createdAt: Long = id,
    ): ArticleAnnotation = ArticleAnnotation(
        id = id,
        uuid = "uuid-$id",
        articleId = 5,
        quote = quote,
        prefix = "",
        suffix = "",
        startOffset = start,
        endOffset = end,
        blockIndex = 0,
        contentHash = "hash",
        textRuleVersion = 1,
        color = color,
        note = note,
        revision = 1,
        createdAt = createdAt,
        updatedAt = createdAt,
    )

    private val sampleAnnotations = listOf(
        ann(
            id = 1, quote = "<b>样本</b> [a](b)", start = 40, end = 50, color = "blue",
            note = "批注 <script>alert(1)</script> | #tag *星号* `code` \\反斜线", createdAt = 30,
        ),
        ann(id = 2, quote = "第一行\n第二行", start = 10, end = 20, color = "green", note = "", createdAt = 20),
        ann(id = 3, quote = "未定位摘录", start = -1, end = -1, color = "pink", note = "保留的批注", createdAt = 10),
        ann(id = 4, quote = "同位置较早", start = 10, end = 15, color = "yellow", note = "批注四", createdAt = 5),
    )

    @Test
    fun annotationsDefaultOffAndNeverLeakIntoSingleOrMultiMdHtml() {
        val options = ExportOptions()
        assertFalse(options.includeAnnotations)
        assertFalse(options.effectiveIncludeAnnotations)
        val content = ExportContentBuilder.article(article(), preview, options, fixed, zone, sampleAnnotations)
        assertTrue(content.annotations.isEmpty())
        val md = ExportMarkdownRenderer.article(content)
        val html = ExportHtmlRenderer.article(content)
        for (text in listOf(md, html)) {
            assertFalse(text.contains("划线高亮与批注"))
            assertFalse(text.contains("样本"))
            assertFalse(text.contains("第一行"))
            assertFalse(text.contains("未定位摘录"))
            assertFalse(text.contains("批注四"))
            assertTrue(text.contains("个人笔记正文"))
            assertTrue(text.contains("AI 要点"))
        }
        assertTrue(content.notice!!.contains("所选"))
        assertTrue(content.notice!!.contains("不包含完整原文正文或离线正文快照"))

        val multi = ExportContentBuilder.multi(
            listOf(article(5, "文章甲"), article(6, "文章乙")), emptyMap(), options, fixed, zone,
            annotationsByArticle = mapOf(5L to sampleAnnotations),
        )
        assertTrue(multi.items.all { it.annotations.isEmpty() })
        val multiMd = ExportMarkdownRenderer.multi(multi)
        val multiHtml = ExportHtmlRenderer.multi(multi)
        assertFalse(multiMd.contains("划线高亮与批注"))
        assertFalse(multiHtml.contains("划线高亮与批注"))
        assertFalse(multiMd.contains("样本"))
        assertFalse(multiHtml.contains("样本"))
        assertFalse(multiMd.contains("批注四"))
        assertFalse(multiHtml.contains("批注四"))
    }

    @Test
    fun includeNotesFalseForcesAnnotationsOffEvenWhenSwitchRequested() {
        val options = ExportOptions(includeNotes = false, hideOriginalLink = true, includeAnnotations = true)
        assertFalse(options.effectiveIncludeAnnotations)
        val content = ExportContentBuilder.article(article(), preview, options, fixed, zone, sampleAnnotations)
        assertTrue(content.annotations.isEmpty())
        assertNull(content.notes)
        assertNull(content.link)
        val md = ExportMarkdownRenderer.article(content)
        val html = ExportHtmlRenderer.article(content)
        for (text in listOf(md, html)) {
            assertFalse(text.contains("划线高亮与批注"))
            assertFalse(text.contains("样本"))
            assertFalse(text.contains("批注四"))
            assertFalse(text.contains(url))
            assertFalse(text.contains("个人笔记正文"))
        }
    }

    @Test
    fun enabledAnnotationsAreSortedByPositionColorNamedAndUnlocatedLastInMdAndHtml() {
        val options = ExportOptions(includeNotes = true, includeAnnotations = true)
        assertTrue(options.effectiveIncludeAnnotations)
        val content = ExportContentBuilder.article(article(), preview, options, fixed, zone, sampleAnnotations)
        assertEquals(4, content.annotations.size)
        assertEquals(
            listOf(4L, 2L, 1L, 3L),
            HighlightAnchorEngine.sortForExport(sampleAnnotations).map { it.id },
        )
        assertEquals(listOf("暖黄", "青绿", "天蓝", "柔粉"), content.annotations.map { it.colorName })
        assertEquals(listOf(true, true, true, false), content.annotations.map { it.located })
        assertNull(content.annotations[1].note)
        assertNotNull(content.annotations[0].note)
        assertEquals(
            listOf("同位置较早", "第一行\n第二行", "<b>样本</b> [a](b)", "未定位摘录"),
            content.annotations.map { it.quote },
        )

        val md = ExportMarkdownRenderer.article(content)
        assertTrue(md.contains("## 划线高亮与批注（4）"))
        assertTrue(md.contains("> 同位置较早"))
        assertTrue(md.contains("> 第一行\n> 第二行"))
        assertTrue(md.contains("- 颜色：暖黄 · 批注：批注四"))
        assertTrue(md.contains("- 颜色：青绿\n\n"))
        assertTrue(md.contains("- 颜色：天蓝 · 批注："))
        assertTrue(md.contains("- 颜色：柔粉 · 批注：保留的批注 · 位置：原文已变化，暂无法定位"))
        // MD 转义：防原生 HTML、链接/图片语法、强调/标题/表格控制符
        assertFalse(md.contains("<b>样本</b>"))
        assertFalse(md.contains("<script>"))
        assertTrue(md.contains("\\<b\\>样本\\</b\\> \\[a\\](b)"))
        assertTrue(md.contains("\\<script\\>alert(1)\\</script\\> \\| \\#tag \\*星号\\* \\`code\\` \\\\反斜线"))
        // 顺序：位置排序，未定位在最后
        assertTrue(md.indexOf("同位置较早") < md.indexOf("第一行"))
        assertTrue(md.indexOf("第一行") < md.indexOf("样本"))
        assertTrue(md.indexOf("样本") < md.indexOf("未定位摘录"))

        val html = ExportHtmlRenderer.article(content)
        assertTrue(html.contains("<h2>划线高亮与批注（4）</h2>"))
        assertTrue(html.contains("<ul class=\"hl-list\">"))
        assertTrue(html.contains("<li class=\"hl-item\">"))
        assertTrue(html.contains("<blockquote class=\"hl-quote\">第一行\n第二行</blockquote>"))
        assertTrue(html.contains("<p class=\"hl-meta\">颜色：暖黄</p>"))
        assertTrue(html.contains("<p class=\"hl-note\">批注：批注四</p>"))
        assertTrue(html.contains("颜色：青绿"))
        assertTrue(html.contains("位置：原文已变化，暂无法定位"))
        assertFalse(html.contains("<b>样本</b>"))
        assertFalse(html.contains("<script>"))
        assertFalse(html.contains("<script"))
        assertTrue(html.contains("&lt;b&gt;样本&lt;/b&gt; [a](b)"))
        assertTrue(html.contains("批注：批注 &lt;script&gt;alert(1)&lt;/script&gt; | #tag *星号* `code` \\反斜线"))
        assertTrue(html.indexOf("同位置较早") < html.indexOf("第一行"))
        assertTrue(html.indexOf("第一行") < html.indexOf("样本"))
        assertTrue(html.indexOf("样本") < html.indexOf("未定位摘录"))
        // 批注正文不写入 article.summary / AI 字段
        assertFalse(content.notes!!.contains("批注四"))
        assertFalse(content.aiSummary!!.contains("批注四"))
    }

    @Test
    fun hideOriginalLinkRemovesUrlFromAllOutputsWhenAnnotationsEnabled() {
        val options = ExportOptions(includeNotes = true, hideOriginalLink = true, includeAnnotations = true)
        val content = ExportContentBuilder.article(article(), preview, options, fixed, zone, sampleAnnotations)
        assertNull(content.link)
        assertEquals(4, content.annotations.size)
        val md = ExportMarkdownRenderer.article(content)
        val html = ExportHtmlRenderer.article(content)
        for (text in listOf(md, html)) {
            assertFalse(text.contains(url))
            assertFalse(text.contains("mp.weixin.qq.com"))
            assertFalse(text.contains("href=\""))
            assertTrue(text.contains("划线高亮与批注（4）"))
        }
        assertTrue(md.contains("批注四"))
        assertTrue(html.contains("批注四"))
    }

    @Test
    fun multiAnnotationsFollowSameTruthTableAndAreGroupedPerArticle() {
        val a1 = article(5, "文章甲")
        val a2 = article(6, "文章乙")
        val on = ExportOptions(includeNotes = true, includeAnnotations = true)
        val content = ExportContentBuilder.multi(
            listOf(a1, a2), emptyMap(), on, fixed, zone,
            annotationsByArticle = mapOf(5L to sampleAnnotations, 6L to emptyList()),
        )
        assertEquals(4, content.items[0].annotations.size)
        assertEquals(0, content.items[1].annotations.size)
        val md = ExportMarkdownRenderer.multi(content)
        val html = ExportHtmlRenderer.multi(content)
        assertEquals(1, Regex("划线高亮与批注（4）").findAll(md).count())
        assertEquals(1, Regex("划线高亮与批注（4）").findAll(html).count())
        assertTrue(md.contains("## 1. 文章甲"))
        assertTrue(md.contains("批注四"))
        assertFalse(md.contains("<b>样本</b>"))
        assertFalse(html.contains("<b>样本</b>"))
        assertTrue(html.contains("&lt;b&gt;样本&lt;/b&gt;"))
        assertTrue(md.indexOf("## 1. 文章甲") < md.indexOf("划线高亮与批注（4）"))
        assertTrue(md.indexOf("划线高亮与批注（4）") < md.indexOf("## 2. 文章乙"))

        val off = ExportContentBuilder.multi(
            listOf(a1, a2), emptyMap(), ExportOptions(includeNotes = true, includeAnnotations = false), fixed, zone,
            annotationsByArticle = mapOf(5L to sampleAnnotations),
        )
        assertFalse(ExportMarkdownRenderer.multi(off).contains("批注四"))
        assertFalse(ExportHtmlRenderer.multi(off).contains("批注四"))

        val noNotes = ExportContentBuilder.multi(
            listOf(a1, a2), emptyMap(), ExportOptions(includeNotes = false, includeAnnotations = true), fixed, zone,
            annotationsByArticle = mapOf(5L to sampleAnnotations),
        )
        assertTrue(noNotes.items.all { it.annotations.isEmpty() })
        assertFalse(ExportMarkdownRenderer.multi(noNotes).contains("批注四"))
        assertFalse(ExportHtmlRenderer.multi(noNotes).contains("批注四"))
    }

    @Test
    fun digestSummaryNeverOutputsAnnotationBodiesEvenWhenSwitchRequested() {
        val digest = DigestData(
            type = DigestType.WEEKLY,
            year = 2026,
            weekOfYear = 52,
            month = 0,
            startMs = 0L,
            endMs = fixed,
            label = "2026 第 52 周",
            rangeLabel = "12-20 ~ 12-26",
            articles = listOf(article()),
            totalCount = 1,
            readCount = 1,
            starredCount = 0,
            hotTags = listOf(HotTag("标签", 1)),
            highlights = listOf(article()),
            localSummary = "本周总结",
        )
        val options = ExportOptions(includeNotes = true, includeAnnotations = true)
        val content = ExportContentBuilder.digest(digest, "AI 周报总结", options, fixed, zone)
        val md = ExportMarkdownRenderer.digest(content)
        val html = ExportHtmlRenderer.digest(content)
        for (text in listOf(md, html)) {
            assertFalse(text.contains("批注四"))
            assertFalse(text.contains("<b>样本</b>"))
            assertFalse(text.contains("划线高亮与批注"))
            assertTrue(text.contains("本周总结"))
            assertTrue(text.contains("AI 周报总结"))
        }
    }
}
