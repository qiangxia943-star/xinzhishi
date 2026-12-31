package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PdfPageCountStoreTest {
    private fun tempDir(): File = Files.createTempDirectory("pdf-meta-test").toFile()

    @Test
    fun metaFileRoundTripAndCacheSurviveSummaryEdit() {
        PdfPageCountStore.clearCacheForTests()
        val base = tempDir()
        val url = "local://pdf/abc123"
        val metaName = PdfPageCountStore.metaFileName(url)
        assertTrue(metaName.endsWith(".pages"))
        assertEquals(64 + 6, metaName.length)

        PdfPageCountStore.remember(base, url, 5)
        assertEquals(5, PdfPageCountStore.readMeta(base, url))

        // 摘要被改成不含“共 N 页”的个人笔记：仍从独立元数据/缓存拿到真实页数 5
        val editedSummary = "我改写的个人笔记，没有任何页数信息"
        var readerCalled = false
        val resolved = PdfPageCountStore.resolve(base, url, null, editedSummary) {
            readerCalled = true
            error("元数据已存在，不应打开原件")
        }
        assertEquals(5, resolved)
        assertFalse(readerCalled)

        // 清空内存缓存后仍从独立元数据文件恢复
        PdfPageCountStore.clearCacheForTests()
        val resolvedFromDisk = PdfPageCountStore.resolve(base, url, null, editedSummary) {
            readerCalled = true
            error("元数据文件应命中")
        }
        assertEquals(5, resolvedFromDisk)
        assertFalse(readerCalled)

        // 独立 Article 字段优先于被编辑摘要：显示与导出仍为 P.3/5 · 60%
        val pdf = Article(
            id = 1, url = url, title = "测试 PDF", account = "本地文件", publishTime = null,
            coverPath = null, summary = editedSummary, tags = emptyList(), folderId = 1, createdAt = 0L,
            itemType = ItemType.PDF.key, progressPage = 3, progressPercent = 60, pdfPageCount = resolved,
        )
        assertEquals("P.3/5", ItemProgressPolicy.compactLabel(pdf))
        assertEquals("第 3 / 5 页 · 60%", ItemProgressPolicy.detailLabel(pdf))
        assertEquals(60, ItemProgressPolicy.progressPercent(pdf))
        assertEquals(5, ItemProgressPolicy.pdfPageCount(pdf))

        val content = ExportContentBuilder.article(pdf, null, ExportOptions(), 1_700_000_000_000L)
        assertEquals("阅读进度：第 3 / 5 页（60%）", content.progressText)
        val md = ExportMarkdownRenderer.article(content)
        val html = ExportHtmlRenderer.article(content)
        assertTrue(md.contains("- **进度**：第 3 / 5 页（60%）"))
        assertTrue(html.contains("第 3 / 5 页（60%）"))
        assertFalse(md.contains("（0%）"))
        assertFalse(html.contains("（0%）"))
    }

    @Test
    fun resolvesFromLocalFileOnceThenCachesWithoutTouchingSummary() {
        PdfPageCountStore.clearCacheForTests()
        val base = tempDir()
        val pdfFile = File(base, "sample.pdf").apply { writeBytes("%PDF-1.4 fake".toByteArray()) }
        val url = "local://pdf/filehash"
        var calls = 0
        val first = PdfPageCountStore.resolve(base, url, pdfFile.absolutePath, "旧摘要 共 99 页") { path ->
            calls++
            assertEquals(pdfFile.absolutePath, path)
            7
        }
        assertEquals(7, first)
        assertEquals(1, calls)
        assertEquals(7, PdfPageCountStore.readMeta(base, url))
        // 清缓存后走独立元数据，不再依赖原件/摘要
        PdfPageCountStore.clearCacheForTests()
        val second = PdfPageCountStore.resolve(base, url, null, "改过的摘要") { error("不应读取") }
        assertEquals(7, second)
        assertEquals(1, calls)

        // 无原件且无元数据时仅 legacy 条目回退 summary 解析
        PdfPageCountStore.clearCacheForTests()
        val legacy = PdfPageCountStore.resolve(
            base,
            "local://pdf/legacy",
            null,
            "PDF 文档 · 共 5 页 · 旧文件.pdf",
        ) { error("无原件") }
        assertEquals(5, legacy)
        val legacyPdf = Article(
            id = 2, url = "local://pdf/legacy", title = "旧 PDF", account = "本地文件", publishTime = null,
            coverPath = null, summary = "PDF 文档 · 共 5 页 · 旧文件.pdf", tags = emptyList(), folderId = 1, createdAt = 0L,
            itemType = ItemType.PDF.key, progressPage = 3, progressPercent = 60,
        )
        assertEquals("P.3/5", ItemProgressPolicy.compactLabel(legacyPdf))
        assertEquals("第 3 / 5 页 · 60%", ItemProgressPolicy.detailLabel(legacyPdf))
    }

    @Test
    fun clearBaseDirRemovesMetaAndCache() {
        PdfPageCountStore.clearCacheForTests()
        val base = tempDir()
        val url = "local://pdf/clear"
        PdfPageCountStore.remember(base, url, 3)
        assertNotNull(PdfPageCountStore.readMeta(base, url))
        PdfPageCountStore.clearBaseDir(base)
        assertEquals(null, PdfPageCountStore.readMeta(base, url))
        // 缓存清空后回退摘要（无元数据）
        assertEquals(0, PdfPageCountStore.resolve(base, url, null, "无页数") { error("x") })
    }
}
