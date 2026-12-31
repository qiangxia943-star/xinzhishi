package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfProgressPolicyTest {
    @Test
    fun convertsPageToPercentAndClampsBounds() {
        // 3 页：1→33%，2→67%，3→100%
        assertEquals(33, PdfProgressPolicy.percentFromPage(1, 3))
        assertEquals(67, PdfProgressPolicy.percentFromPage(2, 3))
        assertEquals(100, PdfProgressPolicy.percentFromPage(3, 3))
        // 5 页：20/40/60/80/100
        assertEquals(20, PdfProgressPolicy.percentFromPage(1, 5))
        assertEquals(40, PdfProgressPolicy.percentFromPage(2, 5))
        assertEquals(60, PdfProgressPolicy.percentFromPage(3, 5))
        assertEquals(80, PdfProgressPolicy.percentFromPage(4, 5))
        assertEquals(100, PdfProgressPolicy.percentFromPage(5, 5))

        assertEquals(1, PdfProgressPolicy.clampPage(0, 5))
        assertEquals(1, PdfProgressPolicy.clampPage(-3, 5))
        assertEquals(5, PdfProgressPolicy.clampPage(99, 5))
        assertEquals(0, PdfProgressPolicy.clampPage(3, 0))
        assertEquals(0, PdfProgressPolicy.percentFromPage(3, 0))
        // 最后一页 100% = 已读完阈值
        assertTrue(ReadingProgressPolicy.isFinished(PdfProgressPolicy.percentFromPage(5, 5)))
        assertTrue(PdfProgressPolicy.hasVisibleProgress(1))
        assertFalse(PdfProgressPolicy.hasVisibleProgress(0))
    }

    @Test
    fun formatsPageLabelsAndRestoreBanner() {
        assertEquals("第 3 / 5 页", PdfProgressPolicy.pageLabel(3, 5))
        assertEquals("第 5 / 5 页", PdfProgressPolicy.pageLabel(99, 5))
        assertEquals("第 1 / 5 页", PdfProgressPolicy.pageLabel(0, 5))
        assertEquals("第 0 页", PdfProgressPolicy.pageLabel(0, 0))

        assertNull(PdfProgressPolicy.compactLabel(0, 5))
        assertNull(PdfProgressPolicy.compactLabel(-1, 5))
        assertEquals("P.3/5", PdfProgressPolicy.compactLabel(3, 5))
        assertEquals("P.5/5", PdfProgressPolicy.compactLabel(99, 5))
        assertEquals("P.3", PdfProgressPolicy.compactLabel(3, 0))

        assertEquals("尚未开始阅读", PdfProgressPolicy.detailLabel(0, 5))
        assertEquals("第 3 / 5 页 · 60%", PdfProgressPolicy.detailLabel(3, 5))
        assertEquals("第 3 页", PdfProgressPolicy.detailLabel(3, 0))

        assertEquals(1, PdfProgressPolicy.restorePage(0, 5))
        assertEquals(1, PdfProgressPolicy.restorePage(-2, 5))
        assertEquals(3, PdfProgressPolicy.restorePage(3, 5))
        assertEquals(5, PdfProgressPolicy.restorePage(99, 5))
        assertEquals(0, PdfProgressPolicy.restorePage(3, 0))

        assertNull(PdfProgressPolicy.restoreBannerText(1, 5))
        assertEquals("已回到上次阅读第 3 页", PdfProgressPolicy.restoreBannerText(3, 5))
        assertEquals("已回到上次阅读第 5 页", PdfProgressPolicy.restoreBannerText(99, 5))
    }

    @Test
    fun roundTripsPageCountInSummaryWithoutSchemaChange() {
        val summary = PdfProgressPolicy.pdfSummary(5, "锂硫电池测试.pdf")
        assertEquals("PDF 文档 · 共 5 页 · 锂硫电池测试.pdf", summary)
        assertEquals(5, PdfProgressPolicy.pageCountFromSummary(summary))
        assertEquals(12, PdfProgressPolicy.pageCountFromSummary("PDF 文档 · 共 12 页 · report.pdf"))
        assertEquals(0, PdfProgressPolicy.pageCountFromSummary("普通文章摘要，无页数"))
        assertEquals(0, PdfProgressPolicy.pageCountFromSummary(null))
        assertEquals(0, PdfProgressPolicy.pageCountFromSummary("共 0 页"))
        assertEquals("PDF 文档 · 共 1 页 · 未命名.pdf", PdfProgressPolicy.pdfSummary(0, ""))
    }

    @Test
    fun unifiedItemProgressPolicyDispatchesByItemType() {
        val base = Article(
            id = 1, url = "https://mp.weixin.qq.com/s/a", title = "t", account = "", publishTime = null,
            coverPath = null, summary = "", tags = emptyList(), folderId = 1, createdAt = 0L,
        )
        val pdf = base.copy(
            itemType = ItemType.PDF.key,
            summary = PdfProgressPolicy.pdfSummary(5, "a.pdf"),
            progressPage = 3,
            progressPercent = 60,
        )
        assertEquals("P.3/5", ItemProgressPolicy.compactLabel(pdf))
        assertEquals("第 3 / 5 页 · 60%", ItemProgressPolicy.detailLabel(pdf))
        assertEquals(60, ItemProgressPolicy.progressPercent(pdf))
        assertTrue(ItemProgressPolicy.hasVisibleProgress(pdf))
        assertEquals("本地文件", ItemProgressPolicy.sourceLabel(pdf))
        assertEquals("PDF 文档", ItemProgressPolicy.titleFallback(pdf))

        val video = base.copy(
            itemType = ItemType.VIDEO.key,
            url = "https://www.bilibili.com/video/BV1xx411c7mD",
            progressSeconds = 330,
        )
        assertEquals("续看 05:30", ItemProgressPolicy.compactLabel(video))
        assertEquals("上次看到 05:30", ItemProgressPolicy.detailLabel(video))
        assertNull(ItemProgressPolicy.progressPercent(video))
        assertTrue(ItemProgressPolicy.hasVisibleProgress(video))
        assertEquals("哔哩哔哩", ItemProgressPolicy.sourceLabel(video))
        assertEquals("视频", ItemProgressPolicy.titleFallback(video))

        val word = base.copy(itemType = ItemType.WORD.key, progressPercent = 42)
        assertEquals("42%", ItemProgressPolicy.compactLabel(word))
        assertEquals("已读 42%", ItemProgressPolicy.detailLabel(word))
        assertEquals(42, ItemProgressPolicy.progressPercent(word))
        assertEquals("本地文件", ItemProgressPolicy.sourceLabel(word))
        assertEquals("Word 文档", ItemProgressPolicy.titleFallback(word))

        val article = base.copy(progressPercent = 0)
        assertNull(ItemProgressPolicy.compactLabel(article))
        assertFalse(ItemProgressPolicy.hasVisibleProgress(article))
        assertEquals("mp.weixin.qq.com", ItemProgressPolicy.sourceLabel(article))
        assertEquals("微信公众号文章", ItemProgressPolicy.titleFallback(article))

        val videoZero = video.copy(progressSeconds = 0)
        assertNull(ItemProgressPolicy.compactLabel(videoZero))
        assertFalse(ItemProgressPolicy.hasVisibleProgress(videoZero))
    }
}
