package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class ExportMultiContentTest {
    private val zone = TimeZone.getTimeZone("Asia/Shanghai")
    private val fixed = 1_766_500_000_000L

    private fun pdfArticle(): Article = Article(
        id = 1, url = "local://pdf/abc", title = "PDF 文献 <script>p</script>", account = "本地文件",
        publishTime = null, coverPath = null, summary = "PDF 个人笔记 <img src=x onerror=alert(1)>",
        tags = listOf("PDF标签"), folderId = 1, createdAt = fixed, itemType = ItemType.PDF.key,
        localFilePath = "/data/user/0/com.xinzhishi.app/files/documents/pdf/abc/a.pdf",
        progressPercent = 60, progressPage = 3, pdfPageCount = 5,
    )
    private fun wordArticle(): Article = Article(
        id = 2, url = "local://word/def", title = "Word 实验记录", account = "本地文件",
        publishTime = null, coverPath = null, summary = "Word 个人笔记 关键数据",
        tags = listOf("Word标签"), folderId = 1, createdAt = fixed + 1000, itemType = ItemType.WORD.key,
        localFilePath = "/data/user/0/com.xinzhishi.app/files/documents/word/def/w.docx",
        progressPercent = 42,
    )
    private fun articleRow(): Article = Article(
        id = 3, url = "https://mp.weixin.qq.com/s/multi1?x=1&y=2", title = "公众号文章 <b>标题</b>",
        account = "电化学 <i>Lab</i>", publishTime = fixed, coverPath = null,
        summary = "文章的个人笔记 & 结论", tags = listOf("锂硫电池", "<script>tag</script>"),
        folderId = 1, createdAt = fixed + 2000, progressPercent = 80,
    )

    private val previews = mapOf(
        1L to ReadingAidPreview("PDF AI 摘要 <em>x</em>", listOf("PDF 要点1 <script>px</script>")),
        3L to ReadingAidPreview("文章 AI 摘要 & 结论", listOf("文章要点1 <img src=x onerror=alert(3)>", "文章要点2")),
    )

    @Test
    fun multiModelAggregatesSelectedMixedTypesAndPreservesPdfPagesAfterSummaryEdit() {
        val content = ExportContentBuilder.multi(
            listOf(pdfArticle(), wordArticle(), articleRow()),
            previews,
            ExportOptions(),
            fixed,
            zone,
        )
        assertEquals("多选导出 · 3 篇资料", content.title)
        assertEquals("多选导出", content.typeLabel)
        assertEquals(3, content.items.size)
        val stats = content.stats.toMap()
        assertEquals("3", stats["资料数"])
        assertEquals("1", stats["PDF"])
        assertEquals("1", stats["Word"])
        assertEquals("1", stats["图文"])
        assertEquals("0", stats["视频"])
        // PDF 摘要被改写为无页数的个人笔记，仍通过独立页数得到第 3 / 5 页（60%）
        assertEquals("阅读进度：第 3 / 5 页（60%）", content.items[0].progressText)
        assertEquals("阅读进度：42%", content.items[1].progressText)
        assertEquals("阅读进度：80%", content.items[2].progressText)
        assertNull(content.items[0].link)
        assertNotNull(content.items[2].link)

        val md = ExportMarkdownRenderer.multi(content)
        assertTrue(md.startsWith("# 多选导出 · 3 篇资料"))
        assertTrue(md.contains("资料数 3 · PDF 1 · Word 1 · 视频 0 · 图文 1"))
        assertTrue(md.contains("## 1. PDF 文献 <script>p</script>"))
        assertTrue(md.contains("## 2. Word 实验记录"))
        assertTrue(md.contains("## 3. 公众号文章 <b>标题</b>"))
        assertTrue(md.contains("- **进度**：第 3 / 5 页（60%）"))
        assertTrue(md.contains("PDF 要点1 <script>px</script>"))
        assertTrue(md.contains("文章的个人笔记 & 结论"))
        assertTrue(md.contains("- **链接**：<https://mp.weixin.qq.com/s/multi1?x=1&y=2>"))
        assertFalse(md.contains("local://"))
        assertFalse(md.contains("/data/user/0"))

        val html = ExportHtmlRenderer.multi(content)
        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertTrue(html.contains("<style>"))
        assertFalse(html.contains("<script"))
        assertFalse(html.contains("<link"))
        assertFalse(html.contains("<img src=x"))
        assertFalse(html.contains("@import"))
        assertTrue(html.contains("PDF 文献 &lt;script&gt;p&lt;/script&gt;"))
        assertTrue(html.contains("电化学 &lt;i&gt;Lab&lt;/i&gt;"))
        assertTrue(html.contains("PDF 个人笔记 &lt;img src=x onerror=alert(1)&gt;"))
        assertTrue(html.contains("文章的个人笔记 &amp; 结论"))
        assertTrue(html.contains("PDF 要点1 &lt;script&gt;px&lt;/script&gt;"))
        assertTrue(html.contains("文章要点1 &lt;img src=x onerror=alert(3)&gt;"))
        assertTrue(html.contains("第 3 / 5 页（60%）"))
        assertTrue(html.contains("href=\"https://mp.weixin.qq.com/s/multi1?x=1&amp;y=2\""))
        assertTrue(html.contains("rel=\"noopener noreferrer\""))
        assertFalse(html.contains("local://"))
        assertFalse(html.contains("/data/user/0"))
    }

    @Test
    fun multiExportPrivacySwitchesApplyUniformlyToAllItemsInMarkdownAndHtml() {
        val articles = listOf(pdfArticle(), wordArticle(), articleRow())
        // 默认都包含
        val full = ExportContentBuilder.multi(articles, previews, ExportOptions(), fixed, zone)
        assertTrue(full.items.all { it.notes != null })
        assertNotNull(full.items[2].link)
        val fullMd = ExportMarkdownRenderer.multi(full)
        val fullHtml = ExportHtmlRenderer.multi(full)
        assertTrue(fullMd.contains("PDF 个人笔记"))
        assertTrue(fullMd.contains("Word 个人笔记 关键数据"))
        assertTrue(fullMd.contains("文章的个人笔记 & 结论"))
        assertTrue(fullMd.contains("mp.weixin.qq.com/s/multi1"))
        assertTrue(fullHtml.contains("PDF 个人笔记"))
        assertTrue(fullHtml.contains("mp.weixin.qq.com/s/multi1"))
        assertTrue(fullHtml.contains("href="))

        // 关闭个人笔记/摘要：所有选中条目的笔记全部移除，链接与 AI 要点保留
        val noNotes = ExportContentBuilder.multi(articles, previews, ExportOptions(includeNotes = false), fixed, zone)
        assertTrue(noNotes.items.all { it.notes == null })
        val noNotesMd = ExportMarkdownRenderer.multi(noNotes)
        val noNotesHtml = ExportHtmlRenderer.multi(noNotes)
        for (text in listOf(noNotesMd, noNotesHtml)) {
            assertFalse(text.contains("PDF 个人笔记"))
            assertFalse(text.contains("Word 个人笔记"))
            assertFalse(text.contains("文章的个人笔记"))
            assertFalse(text.contains("摘要 / 个人笔记"))
            assertFalse(text.contains("onerror=alert(1)>") && false)
        }
        assertTrue(noNotesMd.contains("PDF 要点1"))
        assertTrue(noNotesMd.contains("mp.weixin.qq.com/s/multi1"))
        assertTrue(noNotesHtml.contains("文章要点2"))
        assertTrue(noNotesHtml.contains("mp.weixin.qq.com/s/multi1"))
        assertTrue(noNotesHtml.contains("href="))

        // 开启隐藏原始链接：所有格式/条目都不输出 URL/href，笔记与 AI 要点保留
        val noLink = ExportContentBuilder.multi(articles, previews, ExportOptions(hideOriginalLink = true), fixed, zone)
        assertTrue(noLink.items.all { it.link == null })
        val noLinkMd = ExportMarkdownRenderer.multi(noLink)
        val noLinkHtml = ExportHtmlRenderer.multi(noLink)
        assertFalse(noLinkMd.contains("mp.weixin.qq.com"))
        assertFalse(noLinkHtml.contains("mp.weixin.qq.com"))
        assertFalse(noLinkHtml.contains("href="))
        assertFalse(noLinkMd.contains("https://"))
        assertTrue(noLinkMd.contains("PDF 个人笔记"))
        assertTrue(noLinkHtml.contains("文章的个人笔记 &amp; 结论"))
        assertTrue(noLinkHtml.contains("AI 提炼要点"))

        // 两个脱敏同时开启：URL 与个人笔记全部不输出，AI 要点/标签/标题/PDF 进度保留
        val strict = ExportContentBuilder.multi(
            articles, previews, ExportOptions(includeNotes = false, hideOriginalLink = true), fixed, zone,
        )
        assertTrue(strict.items.all { it.link == null && it.notes == null })
        val strictMd = ExportMarkdownRenderer.multi(strict)
        val strictHtml = ExportHtmlRenderer.multi(strict)
        for (text in listOf(strictMd, strictHtml)) {
            assertFalse(text.contains("mp.weixin.qq.com"))
            assertFalse(text.contains("个人笔记"))
            assertFalse(text.contains("关键数据"))
            assertTrue(text.contains("第 3 / 5 页（60%）"))
            assertTrue(text.contains("AI 提炼要点"))
        }
        assertFalse(strictHtml.contains("href="))
        assertTrue(strictHtml.contains("PDF 要点1 &lt;script&gt;px&lt;/script&gt;"))
        assertTrue(strictMd.contains("#锂硫电池"))
    }

    @Test
    fun multiModelWithEmptyAndVideoItemsIsSafe() {
        val video = Article(
            id = 9, url = "https://www.bilibili.com/video/BV1xx411c7mD", title = "视频 <script>v</script>",
            account = "哔哩哔哩", publishTime = null, coverPath = null,
            summary = "视频简介 我的笔记", tags = listOf("视频标签"), folderId = 1, createdAt = fixed,
            itemType = ItemType.VIDEO.key, progressSeconds = 330,
        )
        val content = ExportContentBuilder.multi(listOf(video), emptyMap(), ExportOptions(), fixed, zone)
        val stats = content.stats.toMap()
        assertEquals("1", stats["视频"])
        assertEquals("观看进度：上次看到 05:30", content.items[0].progressText)
        val html = ExportHtmlRenderer.multi(content)
        assertTrue(html.contains("视频 &lt;script&gt;v&lt;/script&gt;"))
        assertTrue(html.contains("上次看到 05:30"))
        assertFalse(html.contains("<script"))
        val md = ExportMarkdownRenderer.multi(content)
        assertTrue(md.contains("上次看到 05:30"))

        val empty = ExportContentBuilder.multi(emptyList(), emptyMap(), ExportOptions(), fixed, zone)
        assertEquals("多选导出 · 0 篇资料", empty.title)
        assertTrue(empty.items.isEmpty())
        assertTrue(ExportHtmlRenderer.multi(empty).contains("多选导出 · 0 篇资料"))
        assertTrue(ExportMarkdownRenderer.multi(empty).contains("# 多选导出 · 0 篇资料"))
    }
}
