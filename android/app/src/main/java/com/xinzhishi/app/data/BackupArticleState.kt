package com.xinzhishi.app.data

/** 备份 JSON 中单条资料的增量状态（Phase B.2 类型 + 进度 + 原件占位 + PDF 页数） */
data class BackupArticleState(
    val itemType: String = ItemType.ARTICLE.key,
    val localFilePath: String? = null,
    val progressPercent: Int = 0,
    val progressPage: Int = 0,
    val progressSeconds: Int = 0,
    val lastReadAt: Long = 0L,
    val pdfPageCount: Int = 0,
)

/**
 * 备份/还原字段策略（纯 Kotlin，可 JVM 单测）：
 * - 旧版备份缺失 item_type / progress_* / last_read_at / pdf_page_count 时安全回退；
 * - 旧版无 item_type（或空值）的本地原件条目按 url 前缀 / 本地原件扩展名推断真实类型：
 *   `local://pdf/...` → `pdf`；`local://word/...`（及 `.docx`）→ `docx`；`.doc` → `doc`；其余回退 `article`；
 * - DB v5 的 articles.item_type 仍使用规范键（article / pdf / word / video），Word 的 docx/doc 细分由
 *   [canonicalDbItemType] 归一为 `word`，避免破坏既有 v5 数据与全部 UI 类型分发；
 * - 本地原件路径经 resolveLocalPath 校验：仅接受仍在应用私有 documents 目录内且真实存在的文件，
 *   否则记为 null 占位（仍保留条目的 item_type、标题、笔记、标签与阅读进度）；
 * - 缺失原件占位条目再次导入同内容原件时由 DocumentImportCoordinator 在锁内复用它并回填路径。
 */
object BackupArticleStatePolicy {
    fun fromArticle(a: Article): BackupArticleState = BackupArticleState(
        itemType = a.itemTypeEnum.key,
        localFilePath = a.localFilePath,
        progressPercent = ReadingProgressPolicy.normalize(a.progressPercent),
        progressPage = a.progressPage.coerceAtLeast(0),
        progressSeconds = VideoTimePolicy.normalize(a.progressSeconds),
        lastReadAt = a.lastReadAt.coerceAtLeast(0L),
        pdfPageCount = if (a.itemTypeEnum == ItemType.PDF) a.pdfPageCount.coerceAtLeast(0) else 0,
    )

    /**
     * 旧版备份（无 item_type 或空值）类型推断：
     * 优先 `local://pdf` / `local://word` 前缀；`local://word` 再按本地原件/URL 扩展名区分 `.doc` 与 `.docx`；
     * 非 local:// 时按 url 或本地原件扩展名推断；其余沿用原有 fallback `article`。
     */
    fun inferLegacyType(url: String?, localFilePath: String?): String {
        val u = url?.trim()?.lowercase().orEmpty()
        val fileExt = extensionOf(localFilePath)
        val urlExt = urlExtensionOf(u)
        if (u.startsWith("local://pdf/") || u == "local://pdf") return ItemType.PDF.key
        if (u.startsWith("local://word/") || u == "local://word") {
            val fmtExt = if (fileExt.isNotEmpty()) fileExt else urlExt
            return if (fmtExt == "doc") "doc" else "docx"
        }
        val ext = if (fileExt.isNotEmpty()) fileExt else urlExt
        return when (ext) {
            "pdf" -> ItemType.PDF.key
            "docx" -> "docx"
            "doc" -> "doc"
            else -> ItemType.ARTICLE.key
        }
    }

    /** 将备份解码出的类型（含旧版推断的 pdf/docx/doc）归一为 DB v5 规范 item_type 键 */
    fun canonicalDbItemType(itemType: String?): String = when (itemType?.trim()?.lowercase()) {
        "pdf" -> ItemType.PDF.key
        "docx", "doc", "word" -> ItemType.WORD.key
        "video" -> ItemType.VIDEO.key
        else -> ItemType.ARTICLE.key
    }

    private fun extensionOf(path: String?): String {
        val clean = path?.trim()?.substringBefore('?')?.substringBefore('#') ?: return ""
        val name = clean.substringAfterLast('/').substringAfterLast('\\')
        val dot = name.lastIndexOf('.')
        if (dot < 0 || dot == name.lastIndex) return ""
        return name.substring(dot + 1).lowercase()
    }

    private fun urlExtensionOf(url: String): String {
        val clean = url.substringBefore('?').substringBefore('#')
        val name = clean.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        if (dot < 0 || dot == name.lastIndex) return ""
        return name.substring(dot + 1).lowercase()
    }

    /** 从 JSON 对象解码（纯 Kotlin Map，不依赖 Android org.json，可 JVM 单测） */
    fun decode(
        map: Map<*, *>,
        resolveLocalPath: (String?) -> String? = { it?.trim()?.takeIf { s -> s.isNotEmpty() } },
    ): BackupArticleState {
        val rawUrl = map["url"] as? String
        val rawType = map["item_type"] as? String
        val rawLocal = (map["local_file_path"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val local = resolveLocalPath(rawLocal)?.takeIf { it.isNotBlank() }
        val itemType = if (rawType.isNullOrBlank()) {
            // Phase B.3：旧版无 item_type 的本地原件按 url 前缀/扩展名推断，而非一律 article
            inferLegacyType(rawUrl, rawLocal ?: local)
        } else {
            when (val normalized = rawType.trim().lowercase()) {
                "docx" -> "docx"
                "doc" -> "doc"
                else -> ItemType.fromKey(normalized).key
            }
        }
        val canonicalType = canonicalDbItemType(itemType)
        val percent = ReadingProgressPolicy.normalize((map["progress_percent"] as? Number)?.toInt() ?: 0)
        val page = ((map["progress_page"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
        val seconds = VideoTimePolicy.normalize((map["progress_seconds"] as? Number)?.toInt() ?: 0)
        val last = ((map["last_read_at"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
        val pdfCount = if (canonicalType == ItemType.PDF.key) {
            ((map["pdf_page_count"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
        } else {
            0
        }
        return BackupArticleState(
            itemType = itemType,
            localFilePath = local,
            progressPercent = percent,
            progressPage = page,
            progressSeconds = seconds,
            lastReadAt = last,
            pdfPageCount = pdfCount,
        )
    }
}
