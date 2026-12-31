package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class ExportContentTest {
    private val zone = TimeZone.getTimeZone("Asia/Shanghai")
    private val fixedTime = 1_766_217_600_000L // 2025-12-20 前后固定时间戳，仅用于稳定输出格式

    private fun sampleArticle(overrides: Article.() -> Article = { this }): Article = Article(
        id = 7,
        url = "https://mp.weixin.qq.com/s/AbC123?x=1&y=2",
        title = "锂硫电池研究 <script>alert('t')</script>",
        account = "电化学 <b>Lab</b>",
        publishTime = fixedTime,
        coverPath = null,
        summary = "个人笔记 <img src=x onerror=alert(1)> & 关键数据",
        tags = listOf("锂硫电池", "<script>tag</script>"),
        folderId = 1,
        createdAt = fixedTime,
        progressPercent = 42,
        isStarred = true,
    ).overrides()

    private val samplePreview = ReadingAidPreview(
        summary = "AI 摘要 <em>内容</em> & 结论",
        keyPoints = listOf("要点1 <script>x</script> & 结论", "要点2 正常"),
    )

    @Test
    fun htmlEscapesAllUserTextAndBuildsSelfContainedDocument() {
        val content = ExportContentBuilder.article(sampleArticle(), samplePreview, ExportOptions(), fixedTime, zone)
        val html = ExportHtmlRenderer.article(content)
        // 自包含：无脚本、无外链样式/字体/图片
        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertTrue(html.contains("<meta charset=\"UTF-8\">"))
        assertTrue(html.contains("<style>"))
        assertFalse(html.contains("<script"))
        assertFalse(html.contains("<link"))
        assertFalse(html.contains("<img"))
        assertFalse(html.contains("@import"))
        assertFalse(html.contains(" src=\""))
        assertFalse(html.contains("href=\"javascript"))
        // 所有恶意负载被转义
        assertTrue(html.contains("&lt;script&gt;alert(&#39;t&#39;)&lt;/script&gt;"))
        assertTrue(html.contains("电化学 &lt;b&gt;Lab&lt;/b&gt;"))
        assertTrue(html.contains("&lt;img src=x onerror=alert(1)&gt; &amp; 关键数据"))
        assertTrue(html.contains("AI 摘要 &lt;em&gt;内容&lt;/em&gt; &amp; 结论"))
        assertTrue(html.contains("要点1 &lt;script&gt;x&lt;/script&gt; &amp; 结论"))
        assertTrue(html.contains("#&lt;script&gt;tag&lt;/script&gt;"))
        // 原始链接作为安全 href 且 & 在属性/文本中均转义
        assertTrue(html.contains("href=\"https://mp.weixin.qq.com/s/AbC123?x=1&amp;y=2\""))
        assertTrue(html.contains("rel=\"noopener noreferrer\""))
        // 标题中的 <title> 也被转义
        assertTrue(html.contains("<title>锂硫电池研究 &lt;script&gt;alert(&#39;t&#39;)&lt;/script&gt;</title>"))
        // 品牌与导出时间
        assertTrue(html.contains("微信公众号科研"))
        assertTrue(html.contains("导出于"))
    }

    @Test
    fun markdownContainsStructuredContentAndHidesLocalPaths() {
        val content = ExportContentBuilder.article(sampleArticle(), samplePreview, ExportOptions(), fixedTime, zone)
        val md = ExportMarkdownRenderer.article(content)
        assertTrue(md.startsWith("# 锂硫电池研究"))
        assertTrue(md.contains("- **类型**：公众号文章"))
        assertTrue(md.contains("- **来源**：电化学 <b>Lab</b>"))
        assertTrue(md.contains("- **标签**：#锂硫电池 #<script>tag</script>"))
        assertTrue(md.contains("- **链接**：<https://mp.weixin.qq.com/s/AbC123?x=1&y=2>"))
        assertTrue(md.contains("## AI 摘要"))
        assertTrue(md.contains("## AI 提炼要点"))
        assertTrue(md.contains("1. 要点1 <script>x</script> & 结论"))
        assertTrue(md.contains("## 摘要 / 个人笔记"))
        assertTrue(md.contains("个人笔记 <img src=x onerror=alert(1)> & 关键数据"))
        assertTrue(md.contains("- **进度**：42%"))
        assertTrue(md.contains("微信公众号科研"))

        // 本地 PDF：绝不导出 local:// 伪链接与本地绝对路径
        val pdf = sampleArticle {
            copy(
                itemType = ItemType.PDF.key,
                url = "local://pdf/abc123",
                title = "测试方案",
                account = "本地文件",
                summary = "PDF 文档 · 共 5 页 · 测试方案.pdf",
                localFilePath = "/data/user/0/com.xinzhishi.app/files/documents/pdf/abc123/测试方案.pdf",
                progressPage = 3,
                progressPercent = 60,
            )
        }
        val pdfContent = ExportContentBuilder.article(pdf, null, ExportOptions(), fixedTime, zone)
        assertNull(pdfContent.link)
        assertEquals("本地文件", pdfContent.source)
        assertEquals("阅读进度：第 3 / 5 页（60%）", pdfContent.progressText)
        assertTrue(pdfContent.notice.orEmpty().contains("本地导入的PDF 文档"))
        val pdfMd = ExportMarkdownRenderer.article(pdfContent)
        val pdfHtml = ExportHtmlRenderer.article(pdfContent)
        assertFalse(pdfMd.contains("local://"))
        assertFalse(pdfMd.contains("/data/user/0"))
        assertFalse(pdfHtml.contains("local://"))
        assertFalse(pdfHtml.contains("/data/user/0"))
        assertTrue(pdfMd.contains("P.3/5").not() && pdfContent.progressText.orEmpty().contains("第 3 / 5 页"))
    }

    @Test
    fun privacySwitchesRemoveNotesAndOriginalLinkInAllFormats() {
        val article = sampleArticle()
        // 默认：都包含
        val full = ExportContentBuilder.article(article, samplePreview, ExportOptions(), fixedTime, zone)
        assertNotNull(full.link)
        assertNotNull(full.notes)
        val fullHtml = ExportHtmlRenderer.article(full)
        val fullMd = ExportMarkdownRenderer.article(full)
        assertTrue(fullHtml.contains("mp.weixin.qq.com"))
        assertTrue(fullHtml.contains("关键数据"))
        assertTrue(fullMd.contains("mp.weixin.qq.com"))
        assertTrue(fullMd.contains("关键数据"))

        // 关闭「包含个人笔记」：所有格式都不含个人笔记/摘要，但 AI 要点与链接保留
        val noNotes = ExportContentBuilder.article(
            article, samplePreview, ExportOptions(includeNotes = false, hideOriginalLink = false), fixedTime, zone,
        )
        assertNull(noNotes.notes)
        assertNotNull(noNotes.link)
        val noNotesMd = ExportMarkdownRenderer.article(noNotes)
        val noNotesHtml = ExportHtmlRenderer.article(noNotes)
        assertFalse(noNotesMd.contains("关键数据"))
        assertFalse(noNotesMd.contains("个人笔记"))
        assertFalse(noNotesMd.contains("摘要 / 个人笔记"))
        assertTrue(noNotesMd.contains("要点1"))
        assertTrue(noNotesMd.contains("mp.weixin.qq.com"))
        assertFalse(noNotesHtml.contains("关键数据"))
        assertFalse(noNotesHtml.contains("个人笔记"))
        assertTrue(noNotesHtml.contains("要点1"))
        assertTrue(noNotesHtml.contains("mp.weixin.qq.com"))

        // 开启「隐藏原始链接」：所有格式都不含 URL，但笔记与 AI 要点保留
        val noLink = ExportContentBuilder.article(
            article, samplePreview, ExportOptions(includeNotes = true, hideOriginalLink = true), fixedTime, zone,
        )
        assertNull(noLink.link)
        assertNotNull(noLink.notes)
        val noLinkMd = ExportMarkdownRenderer.article(noLink)
        val noLinkHtml = ExportHtmlRenderer.article(noLink)
        assertFalse(noLinkMd.contains("mp.weixin.qq.com"))
        assertFalse(noLinkMd.contains("https://"))
        assertFalse(noLinkHtml.contains("mp.weixin.qq.com"))
        assertFalse(noLinkHtml.contains("href="))
        assertTrue(noLinkMd.contains("关键数据"))
        assertTrue(noLinkHtml.contains("关键数据"))

        // 两个脱敏同时开启：URL 与个人笔记都不输出，AI 要点/标签/标题保留
        val strict = ExportContentBuilder.article(
            article, samplePreview, ExportOptions(includeNotes = false, hideOriginalLink = true), fixedTime, zone,
        )
        assertNull(strict.link)
        assertNull(strict.notes)
        val strictMd = ExportMarkdownRenderer.article(strict)
        val strictHtml = ExportHtmlRenderer.article(strict)
        assertFalse(strictMd.contains("mp.weixin.qq.com"))
        assertFalse(strictMd.contains("关键数据"))
        assertFalse(strictHtml.contains("mp.weixin.qq.com"))
        assertFalse(strictHtml.contains("关键数据"))
        assertTrue(strictMd.contains("AI 提炼要点"))
        assertTrue(strictHtml.contains("AI 提炼要点"))
        assertTrue(strictMd.contains("#锂硫电池"))
        assertTrue(strictHtml.contains("#锂硫电池"))
    }

    @Test
    fun unsafeUrlIsNeverExportedAsLink() {
        val xssUrl = sampleArticle { copy(url = "javascript:alert(1)") }
        val content = ExportContentBuilder.article(xssUrl, null, ExportOptions(), fixedTime, zone)
        assertNull(content.link)
        val html = ExportHtmlRenderer.article(content)
        val md = ExportMarkdownRenderer.article(content)
        assertFalse(html.contains("javascript:"))
        assertFalse(md.contains("javascript:"))
        assertFalse(html.contains("href="))

        val dataUrl = sampleArticle { copy(url = "data:text/html,<script>alert(1)</script>") }
        val content2 = ExportContentBuilder.article(dataUrl, null, ExportOptions(), fixedTime, zone)
        assertNull(content2.link)
        assertFalse(ExportHtmlRenderer.article(content2).contains("data:text/html"))

        val quotedUrl = sampleArticle { copy(url = "https://example.com/a\" onclick=\"alert(1)") }
        val content3 = ExportContentBuilder.article(quotedUrl, null, ExportOptions(), fixedTime, zone)
        assertNull(content3.link)
        assertFalse(ExportHtmlRenderer.article(content3).contains("onclick="))
    }

    @Test
    fun exportsVideoMetadataProgressAndHonestNotice() {
        val video = sampleArticle {
            copy(
                itemType = ItemType.VIDEO.key,
                url = "https://www.bilibili.com/video/BV1xx411c7mD",
                title = "哔哩哔哩视频 · 未获取到标题",
                account = "哔哩哔哩",
                summary = "未能获取视频简介（可能无网络或平台未提供）；打开播放页可跳转哔哩哔哩观看。",
                progressSeconds = 330,
                tags = emptyList(),
            )
        }
        val content = ExportContentBuilder.article(video, null, ExportOptions(), fixedTime, zone)
        assertEquals("视频", content.typeLabel)
        assertEquals("哔哩哔哩", content.source)
        assertEquals("https://www.bilibili.com/video/BV1xx411c7mD", content.link)
        assertEquals("观看进度：上次看到 05:30", content.progressText)
        assertTrue(content.notice.orEmpty().contains("不包含视频文件或字幕"))
        val md = ExportMarkdownRenderer.article(content)
        assertEquals("观看进度：上次看到 05:30", content.progressText)
        assertTrue(md.contains("- **进度**：上次看到 05:30"))
        assertTrue(md.contains("时间"))
        assertTrue(ExportHtmlRenderer.article(content).contains("上次看到 05:30"))
    }

    @Test
    fun digestMarkdownAndHtmlRespectPrivacyAndEscapeXss() {
        val article1 = sampleArticle()
        val article2 = sampleArticle {
            copy(
                id = 8,
                itemType = ItemType.PDF.key,
                url = "local://pdf/xyz",
                title = "PDF 资料 <script>b</script>",
                account = "本地文件",
                summary = "PDF 文档 · 共 5 页 · 资料.pdf",
                tags = listOf("PDF标签"),
                progressPage = 3,
            )
        }
        val digest = DigestData(
            type = DigestType.WEEKLY,
            year = 2025,
            weekOfYear = 51,
            month = 0,
            startMs = fixedTime - 1000,
            endMs = fixedTime + 1000,
            label = "第 51 周（12.15–12.21）<b>",
            rangeLabel = "12.15–12.21",
            articles = listOf(article1, article2),
            totalCount = 2,
            readCount = 1,
            starredCount = 1,
            hotTags = listOf(HotTag("锂硫电池", 3), HotTag("<script>", 1)),
            highlights = listOf(article1),
            localSummary = "本周收藏 2 篇，关注 <script>alert(1)</script> & 电化学。",
        )
        val aiSummary = "AI 总结 <img src=x onerror=alert(2)> & 建议精读"
        val content = ExportContentBuilder.digest(digest, aiSummary, ExportOptions(), fixedTime, zone)
        assertEquals("阅读周报 · 第 51 周（12.15–12.21）<b>", content.title)
        assertEquals(listOf("收藏" to "2", "已读" to "1", "星标" to "1"), content.stats)
        assertEquals(2, content.items.size)

        val md = ExportMarkdownRenderer.digest(content)
        assertTrue(md.startsWith("# 阅读周报"))
        assertTrue(md.contains("收藏 2 · 已读 1 · 星标 1"))
        assertTrue(md.contains("#锂硫电池 · 3"))
        assertTrue(md.contains("## 本期总结"))
        assertTrue(md.contains("## AI 总结"))
        assertTrue(md.contains("AI 总结 <img src=x onerror=alert(2)> & 建议精读"))
        assertTrue(md.contains("https://mp.weixin.qq.com/s/AbC123?x=1&y=2"))
        assertTrue(md.contains("个人笔记 <img src=x onerror=alert(1)> & 关键数据"))
        assertFalse(md.contains("local://"))

        val html = ExportHtmlRenderer.digest(content)
        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertFalse(html.contains("<script"))
        assertFalse(html.contains("<img src=x"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt; &amp; 电化学"))
        assertTrue(html.contains("AI 总结 &lt;img src=x onerror=alert(2)&gt; &amp; 建议精读"))
        assertTrue(html.contains("#&lt;script&gt; · 1"))
        assertTrue(html.contains("href=\"https://mp.weixin.qq.com/s/AbC123?x=1&amp;y=2\""))
        assertFalse(html.contains("local://"))
        assertFalse(html.contains("<link"))
        assertFalse(html.contains("@import"))

        // 隐藏链接：MD/HTML 都不再包含公众号 URL
        val hiddenLink = ExportContentBuilder.digest(
            digest, aiSummary, ExportOptions(includeNotes = true, hideOriginalLink = true), fixedTime, zone,
        )
        val hiddenMd = ExportMarkdownRenderer.digest(hiddenLink)
        val hiddenHtml = ExportHtmlRenderer.digest(hiddenLink)
        assertFalse(hiddenMd.contains("mp.weixin.qq.com"))
        assertFalse(hiddenHtml.contains("mp.weixin.qq.com"))
        assertFalse(hiddenHtml.contains("href="))
        assertTrue(hiddenHtml.contains("关键数据"))

        // 关闭个人笔记：文章摘要/笔记不输出，本期总结与 AI 总结保留
        val noNotes = ExportContentBuilder.digest(
            digest, aiSummary, ExportOptions(includeNotes = false, hideOriginalLink = false), fixedTime, zone,
        )
        val noNotesMd = ExportMarkdownRenderer.digest(noNotes)
        val noNotesHtml = ExportHtmlRenderer.digest(noNotes)
        assertFalse(noNotesMd.contains("关键数据"))
        assertFalse(noNotesHtml.contains("关键数据"))
        assertFalse(noNotesHtml.contains("关键数据"))
        assertTrue(noNotesMd.contains("本周收藏 2 篇"))
        assertTrue(noNotesHtml.contains("AI 总结"))
        assertTrue(noNotesHtml.contains("mp.weixin.qq.com"))
        assertNull(noNotes.items[0].note)

        // 空汇总也能安全导出
        val emptyDigest = digest.copy(articles = emptyList(), totalCount = 0, readCount = 0, starredCount = 0, hotTags = emptyList())
        val emptyContent = ExportContentBuilder.digest(emptyDigest, null, ExportOptions(), fixedTime, zone)
        val emptyMd = ExportMarkdownRenderer.digest(emptyContent)
        val emptyHtml = ExportHtmlRenderer.digest(emptyContent)
        assertTrue(emptyMd.contains("本周期内没有收藏"))
        assertTrue(emptyHtml.contains("本周期内没有收藏"))
        assertFalse(emptyHtml.contains("<script"))
    }

    @Test
    fun htmlSafetyEscapesAndFiltersUnsafeUrls() {
        assertEquals("&amp;&lt;&gt;&quot;&#39;", HtmlSafety.escape("&<>\"'"))
        assertEquals("", HtmlSafety.escape(null))
        assertEquals("https://example.com/a?b=1&c=2", HtmlSafety.safeHttpUrl(" https://example.com/a?b=1&c=2 "))
        assertEquals("http://example.com", HtmlSafety.safeHttpUrl("http://example.com"))
        assertNull(HtmlSafety.safeHttpUrl("javascript:alert(1)"))
        assertNull(HtmlSafety.safeHttpUrl("JavaScript:alert(1)"))
        assertNull(HtmlSafety.safeHttpUrl("data:text/html,<script>alert(1)</script>"))
        assertNull(HtmlSafety.safeHttpUrl("file:///etc/passwd"))
        assertNull(HtmlSafety.safeHttpUrl("//example.com/x"))
        assertNull(HtmlSafety.safeHttpUrl("https://example.com/a b"))
        assertNull(HtmlSafety.safeHttpUrl("https://example.com/\"onclick=1"))
        assertNull(HtmlSafety.safeHttpUrl("https://"))
        assertNull(HtmlSafety.safeHttpUrl(""))
        assertNull(HtmlSafety.safeHttpUrl(null))
        assertEquals("https://example.com/a?b=1&amp;c=2", HtmlSafety.safeHref("https://example.com/a?b=1&c=2"))
        assertNull(HtmlSafety.safeHref("javascript:alert(1)"))
        val exported = ExportContentBuilder.formatDateTime(fixedTime, zone)
        assertTrue(Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}""").matches(exported))
    }
}
