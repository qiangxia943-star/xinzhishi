package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupArticleStateTest {
    private fun samplePdf(): Article = Article(
        id = 11, url = "local://pdf/hash1", title = "PDF 资料", account = "本地文件",
        publishTime = null, coverPath = null, summary = "PDF 文档 · 共 5 页 · 资料.pdf",
        tags = listOf("PDF"), folderId = 1, createdAt = 1000L, itemType = ItemType.PDF.key,
        localFilePath = "/data/user/0/com.xinzhishi.app/files/documents/pdf/hash1/资料.pdf",
        progressPercent = 60, progressPage = 3, progressSeconds = 0, lastReadAt = 1111L, pdfPageCount = 5,
    )

    @Test
    fun encodesAndDecodesAllFourItemTypesWithProgress() {
        val articles = listOf(
            samplePdf(),
            Article(
                id = 12, url = "local://word/hash2", title = "Word 记录", account = "本地文件",
                publishTime = null, coverPath = null, summary = "Word 笔记", tags = listOf("Word"), folderId = 1,
                createdAt = 2000L, itemType = ItemType.WORD.key, progressPercent = 42, lastReadAt = 2222L,
            ),
            Article(
                id = 13, url = "https://www.bilibili.com/video/BV1xx411c7mD", title = "视频", account = "哔哩哔哩",
                publishTime = null, coverPath = null, summary = "视频简介", tags = emptyList(), folderId = 1,
                createdAt = 3000L, itemType = ItemType.VIDEO.key, progressSeconds = 330, lastReadAt = 3333L,
            ),
            Article(
                id = 14, url = "https://mp.weixin.qq.com/s/abc", title = "文章", account = "号",
                publishTime = 4000L, coverPath = null, summary = "笔记", tags = listOf("标签"), folderId = 1,
                createdAt = 4000L, itemType = ItemType.ARTICLE.key, progressPercent = 77, lastReadAt = 4444L,
            ),
        )
        val encoded = articles.map { a ->
            val s = BackupArticleStatePolicy.fromArticle(a)
            backupJsonMap(
                url = a.url,
                itemType = s.itemType,
                localFilePath = s.localFilePath,
                progressPercent = s.progressPercent,
                progressPage = s.progressPage,
                progressSeconds = s.progressSeconds,
                lastReadAt = s.lastReadAt,
                pdfPageCount = s.pdfPageCount,
            )
        }
        val decodeWithPath = { raw: String? -> raw } // 模拟原件存在
        val states = encoded.map { BackupArticleStatePolicy.decode(it, decodeWithPath) }
        assertEquals(ItemType.PDF.key, states[0].itemType)
        assertEquals(3, states[0].progressPage)
        assertEquals(60, states[0].progressPercent)
        assertEquals(0, states[0].progressSeconds)
        assertEquals(1111L, states[0].lastReadAt)
        assertEquals(5, states[0].pdfPageCount)
        assertEquals("/data/user/0/com.xinzhishi.app/files/documents/pdf/hash1/资料.pdf", states[0].localFilePath)

        assertEquals(ItemType.WORD.key, states[1].itemType)
        assertEquals(42, states[1].progressPercent)
        assertEquals(2222L, states[1].lastReadAt)

        assertEquals(ItemType.VIDEO.key, states[2].itemType)
        assertEquals(330, states[2].progressSeconds)
        assertEquals(3333L, states[2].lastReadAt)

        assertEquals(ItemType.ARTICLE.key, states[3].itemType)
        assertEquals(77, states[3].progressPercent)
        assertEquals(4444L, states[3].lastReadAt)
    }

    private fun backupJsonMap(
        url: String,
        itemType: String? = null,
        localFilePath: String? = null,
        progressPercent: Int? = null,
        progressPage: Int? = null,
        progressSeconds: Int? = null,
        lastReadAt: Long? = null,
        pdfPageCount: Int? = null,
    ): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m["url"] = url
        m["title"] = "t"
        m["summary"] = "s"
        m["tags"] = emptyList<String>()
        if (itemType != null) m["item_type"] = itemType
        if (localFilePath != null) m["local_file_path"] = localFilePath
        if (progressPercent != null) m["progress_percent"] = progressPercent
        if (progressPage != null) m["progress_page"] = progressPage
        if (progressSeconds != null) m["progress_seconds"] = progressSeconds
        if (lastReadAt != null) m["last_read_at"] = lastReadAt
        if (pdfPageCount != null) m["pdf_page_count"] = pdfPageCount
        return m
    }

    @Test
    fun oldBackupWithoutNewFieldsDefaultsToArticleAndZeroProgress() {
        // 旧版 v2 备份仅含基础字段（无 item_type / progress_* / local_file_path）
        val old = LinkedHashMap<String, Any?>().apply {
            put("url", "https://mp.weixin.qq.com/s/old")
            put("title", "旧文章")
            put("summary", "旧摘要")
            put("tags", listOf("旧标签"))
            put("is_read", true)
            put("is_starred", false)
        }
        val state = BackupArticleStatePolicy.decode(old) { raw -> raw }
        assertEquals(ItemType.ARTICLE.key, state.itemType)
        assertNull(state.localFilePath)
        assertEquals(0, state.progressPercent)
        assertEquals(0, state.progressPage)
        assertEquals(0, state.progressSeconds)
        assertEquals(0L, state.lastReadAt)
        assertEquals(0, state.pdfPageCount)

        // 未知/空 item_type 同样安全回退 article
        val unknown = old + mapOf("item_type" to "unknown_future_type")
        assertEquals(ItemType.ARTICLE.key, BackupArticleStatePolicy.decode(unknown) { null }.itemType)
    }

    @Test
    fun missingLocalOriginalBecomesPlaceholderWhilePreservingTypeAndProgress() {
        val map = backupJsonMap(
            url = "local://pdf/hash-missing",
            itemType = "pdf",
            localFilePath = "/data/user/0/com.xinzhishi.app/files/documents/pdf/hash-missing/缺失.pdf",
            progressPercent = 60,
            progressPage = 3,
            lastReadAt = 999L,
            pdfPageCount = 5,
        )
        // 空库还原时原件不存在：resolveLocalPath 校验失败返回 null，其余类型/进度/页数保留为占位条目
        val placeholder = BackupArticleStatePolicy.decode(map) { raw -> if (raw != null && raw.contains("不存在")) raw else null }
        assertEquals("pdf", placeholder.itemType)
        assertNull(placeholder.localFilePath)
        assertEquals(60, placeholder.progressPercent)
        assertEquals(3, placeholder.progressPage)
        assertEquals(999L, placeholder.lastReadAt)
        assertEquals(5, placeholder.pdfPageCount)
        assertTrue(placeholder.localFilePath == null)

        // 同一设备文件仍在时可恢复真实路径（仅应用私有 documents 校验函数负责）；
        // 缺失占位条目重新导入同内容原件由 DocumentImportCoordinator 复用该条目补回路径（见协调器单测）
        val restored = BackupArticleStatePolicy.decode(map) { raw -> raw?.takeIf { it.endsWith("缺失.pdf") } }
        assertEquals("/data/user/0/com.xinzhishi.app/files/documents/pdf/hash-missing/缺失.pdf", restored.localFilePath)
        assertEquals(3, restored.progressPage)
        assertEquals(60, restored.progressPercent)
        assertEquals(5, restored.pdfPageCount)
    }

    @Test
    fun progressValuesAreClampedAndPdfPageCountIgnoredForNonPdf() {
        val map = backupJsonMap(
            url = "local://word/h", itemType = "word", progressPercent = 250, progressPage = -3,
            progressSeconds = -10, lastReadAt = -5L, pdfPageCount = 9,
        )
        val state = BackupArticleStatePolicy.decode(map) { null }
        assertEquals(ItemType.WORD.key, state.itemType)
        assertEquals(100, state.progressPercent)
        assertEquals(0, state.progressPage)
        assertEquals(0, state.progressSeconds)
        assertEquals(0L, state.lastReadAt)
        assertEquals(0, state.pdfPageCount)

        val videoMap = backupJsonMap("https://youtu.be/abc", itemType = "video", progressSeconds = 99_999_999)
        val video = BackupArticleStatePolicy.decode(videoMap) { null }
        assertEquals(VideoTimePolicy.MAX_SECONDS, video.progressSeconds)
    }

    @Test
    fun legacyBackupWithoutItemTypeInfersLocalPdfAndWordFormats() {
        // 旧版无 item_type：local://pdf → pdf（保持 pdf_page_count）
        val legacyPdf = BackupArticleStatePolicy.decode(
            mapOf(
                "url" to "local://pdf/3274ec8a",
                "local_file_path" to "/data/user/0/com.xinzhishi.app/files/documents/pdf/3274ec8a/report.pdf",
                "progress_page" to 3,
                "progress_percent" to 60,
                "pdf_page_count" to 5,
            ),
        ) { null }
        assertEquals("pdf", legacyPdf.itemType)
        assertEquals(ItemType.PDF.key, BackupArticleStatePolicy.canonicalDbItemType(legacyPdf.itemType))
        assertEquals(5, legacyPdf.pdfPageCount)
        assertEquals(3, legacyPdf.progressPage)
        assertEquals(60, legacyPdf.progressPercent)

        // local://word：.docx（及缺 local_file_path 默认 docx）→ docx
        val legacyDocx = BackupArticleStatePolicy.decode(
            mapOf(
                "url" to "local://word/53085082",
                "local_file_path" to "/data/user/0/com.xinzhishi.app/files/documents/word/53085082/a.docx",
                "progress_percent" to 25,
            ),
        ) { null }
        assertEquals("docx", legacyDocx.itemType)
        assertEquals(ItemType.WORD.key, BackupArticleStatePolicy.canonicalDbItemType(legacyDocx.itemType))
        assertEquals(25, legacyDocx.progressPercent)
        val legacyDocxNoPath = BackupArticleStatePolicy.decode(mapOf("url" to "local://word/abc")) { null }
        assertEquals("docx", legacyDocxNoPath.itemType)
        assertEquals(ItemType.WORD.key, BackupArticleStatePolicy.canonicalDbItemType(legacyDocxNoPath.itemType))

        // local://word + .doc → doc（同样归一为 DB 规范 word）
        val legacyDoc = BackupArticleStatePolicy.decode(
            mapOf(
                "url" to "local://word/olddoc",
                "local_file_path" to "/data/user/0/com.xinzhishi.app/files/documents/word/olddoc/旧文档.DOC",
            ),
        ) { null }
        assertEquals("doc", legacyDoc.itemType)
        assertEquals(ItemType.WORD.key, BackupArticleStatePolicy.canonicalDbItemType(legacyDoc.itemType))
        assertEquals(0, legacyDoc.pdfPageCount)

        // 空字符串 item_type 也按旧版推断
        val blankType = BackupArticleStatePolicy.decode(mapOf("url" to "local://pdf/hash", "item_type" to "  ")) { null }
        assertEquals("pdf", blankType.itemType)

        // 非 local:// 但扩展名可判定
        assertEquals("pdf", BackupArticleStatePolicy.inferLegacyType("https://example.com/a.pdf?x=1", null))
        assertEquals("docx", BackupArticleStatePolicy.inferLegacyType("https://example.com/a.docx", null))
        assertEquals("doc", BackupArticleStatePolicy.inferLegacyType("https://example.com/a.doc", null))
        // 其余沿用 article 回退
        assertEquals("article", BackupArticleStatePolicy.inferLegacyType("https://mp.weixin.qq.com/s/old", null))
        assertEquals("article", BackupArticleStatePolicy.decode(mapOf("url" to "https://mp.weixin.qq.com/s/old")) { null }.itemType)
    }

    @Test
    fun canonicalDbItemTypeKeepsV5SchemaKeysForAllTypes() {
        assertEquals("pdf", BackupArticleStatePolicy.canonicalDbItemType("pdf"))
        assertEquals("pdf", BackupArticleStatePolicy.canonicalDbItemType("PDF"))
        assertEquals("word", BackupArticleStatePolicy.canonicalDbItemType("docx"))
        assertEquals("word", BackupArticleStatePolicy.canonicalDbItemType("doc"))
        assertEquals("word", BackupArticleStatePolicy.canonicalDbItemType("word"))
        assertEquals("video", BackupArticleStatePolicy.canonicalDbItemType("video"))
        assertEquals("article", BackupArticleStatePolicy.canonicalDbItemType("article"))
        assertEquals("article", BackupArticleStatePolicy.canonicalDbItemType("unknown_future_type"))
        assertEquals("article", BackupArticleStatePolicy.canonicalDbItemType(null))
        // 显式 item_type=docx/doc 也可正确还原为 Word（归一 DB 键）
        val explicitDocx = BackupArticleStatePolicy.decode(mapOf("url" to "local://word/x", "item_type" to "docx"))
        assertEquals("docx", explicitDocx.itemType)
        assertEquals("word", BackupArticleStatePolicy.canonicalDbItemType(explicitDocx.itemType))
        val explicitDoc = BackupArticleStatePolicy.decode(mapOf("url" to "local://word/x", "item_type" to "doc"))
        assertEquals("doc", explicitDoc.itemType)
        assertEquals("word", BackupArticleStatePolicy.canonicalDbItemType(explicitDoc.itemType))
    }
}
