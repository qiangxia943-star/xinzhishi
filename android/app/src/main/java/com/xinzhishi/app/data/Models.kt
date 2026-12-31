package com.xinzhishi.app.data

data class Folder(
    val id: Long,
    val name: String,
    val createdAt: Long,
    val sortOrder: Int,
)

data class Article(
    val id: Long,
    val url: String,
    val title: String,
    val account: String,
    val publishTime: Long?,
    val coverPath: String?,
    val summary: String,
    val tags: List<String>,
    val folderId: Long,
    val createdAt: Long,
    val isRead: Boolean = false,
    val isStarred: Boolean = false,
    /** DB v5：资料类型 article / pdf / word / video（Phase A 以 article 为主） */
    val itemType: String = ItemType.ARTICLE.key,
    /** DB v5：PDF / Word 本地文件路径（Phase B 使用） */
    val localFilePath: String? = null,
    /** DB v5：文章阅读进度 0..100 */
    val progressPercent: Int = 0,
    /** DB v5：PDF 页码（Phase B 使用） */
    val progressPage: Int = 0,
    /** DB v5：视频秒数（Phase B 使用） */
    val progressSeconds: Int = 0,
    /** DB v5：最近阅读/预览时间戳 */
    val lastReadAt: Long = 0L,
    /** 非 DB 列：PDF 真实总页数（由本地原件/独立元数据文件/缓存解析，编辑摘要不影响） */
    val pdfPageCount: Int = 0,
) {
    val itemTypeEnum: ItemType
        get() = ItemType.fromKey(itemType)
}

/**
 * DB v9：阅读页划线高亮与批注（每条逻辑记录独立，重叠区按 [startOffset,endOffset) 原子切分渲染）。
 * 锚点字段在原文变化后绝不自动改写，恢复失败时保持原值并在列表/导出中诚实标注「未定位」。
 */
data class ArticleAnnotation(
    val id: Long,
    val uuid: String,
    val articleId: Long,
    val quote: String,
    val prefix: String = "",
    val suffix: String = "",
    val startOffset: Int = -1,
    val endOffset: Int = -1,
    val blockIndex: Int = -1,
    val contentHash: String = "",
    val textRuleVersion: Int = 1,
    val color: String = HighlightColor.YELLOW.key,
    val note: String = "",
    val revision: Int = 1,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val colorEnum: HighlightColor
        get() = HighlightColor.fromKey(color) ?: HighlightColor.YELLOW

    val hasNote: Boolean
        get() = note.isNotBlank()

    /** 是否持有一个可用的已定位锚点（原文变化后仍可能恢复失败，由锚点引擎决定）。 */
    val hasStoredRange: Boolean
        get() = startOffset >= 0 && endOffset > startOffset
}

/** DB v9：文章离线正文快照元数据（物理文件在 files/article_snapshots/）。 */
data class ArticleSnapshot(
    val articleId: Long,
    val filePath: String,
    val contentHash: String,
    val textRuleVersion: Int = 1,
    val savedAt: Long,
    val byteSize: Long = 0L,
)

/** 新建高亮时的冻结锚点（由 JS captureSelection + Kotlin contentHash 组成）。 */
data class AnnotationAnchor(
    val quote: String,
    val startOffset: Int,
    val endOffset: Int,
    val prefix: String = "",
    val suffix: String = "",
    val blockIndex: Int = -1,
    val contentHash: String = "",
    val textRuleVersion: Int = HighlightAnchorEngine.TEXT_RULE_VERSION,
)

/** 批注乐观锁更新结果：成功 / 修订冲突 / 记录不存在 / 清空代次过期。 */
sealed class AnnotationUpdateResult {
    data class Updated(val row: ArticleAnnotation) : AnnotationUpdateResult()
    /** P1-9：进入仓库锁后、DB 写入前被最终闸门拒绝（导航/动作代次已失效），未写库。 */
    data class Rejected(val reason: String) : AnnotationUpdateResult()
    data object Conflict : AnnotationUpdateResult()
    data object Missing : AnnotationUpdateResult()
    data object Stale : AnnotationUpdateResult()
}

sealed interface TimelineRow {
    data class YearHeader(val year: Int, val count: Int) : TimelineRow
    data class MonthHeader(val year: Int, val month: Int, val count: Int) : TimelineRow
    data class DayHeader(val year: Int, val month: Int, val day: Int, val weekday: String, val count: Int) : TimelineRow
    data class ArticleRow(val article: Article) : TimelineRow
    data class AlbumRow(val dayKey: String, val rowIndex: Int, val items: List<Article>) : TimelineRow
}

/** 统一资料类型（articles.item_type，DB v5）；Phase A 仅公众号文章，后续扩展 PDF/Word/视频 */
enum class ItemType(val key: String, val label: String, val badge: String) {
    ARTICLE("article", "公众号文章", "图文"),
    PDF("pdf", "PDF 文档", "PDF"),
    WORD("word", "Word 文档", "Word"),
    VIDEO("video", "视频", "视频"),
    ;

    companion object {
        fun fromKey(raw: String?): ItemType {
            val key = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.key == key } ?: ARTICLE
        }
    }
}

enum class ArticleFilter {
    ALL, UNREAD, STARRED
}

/** 底部悬浮导航的主视图；RECOMMEND 受设置开关 recommendations_enabled 控制（默认开启） */
enum class MainTab(val label: String, val compactLabel: String) {
    LIBRARY("收藏", "收藏"),
    TIMELINE("时间", "时间"),
    RECOMMEND("推荐", "推荐"),
    STARMAP("星图", "星图"),
    PROFILE("设置", "设置"),
}

/** 推荐源（DB v6 feed_sources） */
data class FeedSource(
    val id: Long,
    val name: String,
    val type: String,
    val url: String,
    val enabled: Boolean,
    val lastFetchedAt: Long?,
    val createdAt: Long,
    /** DB v8：最近一次尝试时间（成功或失败） */
    val lastAttemptAt: Long? = null,
    /** DB v8：格式 "<kind>|<中文可读短文案，≤120字，已脱敏>"；NULL=上次尝试成功 */
    val lastError: String? = null,
) {
    val isCustom: Boolean
        get() = type.equals("rss", ignoreCase = true) || type.equals("atom", ignoreCase = true)

    val typeLabel: String
        get() = when (type.lowercase()) {
            "arxiv" -> "arXiv"
            "openalex" -> "OpenAlex"
            "crossref" -> "Crossref"
            "atom" -> "Atom"
            else -> "RSS"
        }

    val errorKind: String?
        get() = lastError?.substringBefore('|')?.takeIf { it.isNotBlank() }

    val errorMessage: String?
        get() = lastError?.substringAfter('|', "")?.takeIf { it.isNotBlank() }

    val isExperimental: Boolean
        get() = type.equals("crossref", ignoreCase = true)
}

/** 推荐源健康状态（由 FeedSource.lastFetchedAt/lastAttemptAt/lastError 推导，零多余列） */
enum class SourceHealth { NEVER, OK, STALE_WARN, STALE_EXPIRED, ERROR }

object RecommendZhKind {
    const val NATIVE = "native"
    const val AI = "ai"
    const val RULE = "rule"
    const val NONE = "none"
}

/** 推荐要点来源类型（DB v8 recommendations.brief_kind） */
object RecommendBriefKind {
    const val AI = "ai"                   // AI 中文要点
    const val EXTRACT = "extract"         // 英文原文摘要摘录（未翻译）
    const val NATIVE = "native"           // 中文源正文节选提炼
    const val NO_ABSTRACT = "no_abstract" // 无摘要或有效摘要过短
    const val NONE = "none"               // 迁移旧行待离线回填
}

/** 推荐条目（DB v8 recommendations；sourceName/sourceType 来自 feed_sources 连接查询） */
data class Recommendation(
    val id: Long,
    val sourceId: Long,
    val externalId: String,
    val title: String,
    val description: String,
    val url: String,
    val publishedAt: Long?,
    val matchTags: List<String>,
    val aiSummary: String?,
    val isRead: Boolean,
    val isStarred: Boolean,
    val importedToLibrary: Boolean,
    val createdAt: Long,
    val sourceName: String = "",
    val sourceType: String = "",
    val titleZh: String? = null,
    val summaryZh: String? = null,
    val zhKind: String = RecommendZhKind.NONE,
    val lang: String? = null,
    /** DB v8：主要内容（AI 中文要点 / 原文摘录 / 中文原文节选 / 缺失说明） */
    val briefContent: String? = null,
    /** DB v8：目的（可为空 → UI 显示诚实说明） */
    val briefPurpose: String? = null,
    /** DB v8：RecommendBriefKind.* */
    val briefKind: String = RecommendBriefKind.NONE,
    /** DB v8：本地规则版本，规则升级后自动重算（不动 ai 行） */
    val briefVersion: Int = 0,
    /** DB v8：AI 生成时间（本地规则为 null） */
    val briefAt: Long? = null,
    /** DB v8：生成所用模型名（仅展示，不含 Key） */
    val briefModel: String? = null,
    /** DB v8：自动重试次数上限 2，手动触发清零 */
    val briefAttempts: Int = 0,
    /** DB v8：跨源去重键 */
    val dedupeKey: String? = null,
) {
    val displayZhTitle: String
        get() = titleZh?.takeIf { it.isNotBlank() && zhKind in setOf(RecommendZhKind.NATIVE, RecommendZhKind.AI) }
            ?: title

    val zhSourceBadge: String
        get() = briefSourceBadge

    val briefSourceBadge: String
        get() = when (briefKind) {
            RecommendBriefKind.AI -> "AI 中文要点"
            RecommendBriefKind.EXTRACT -> "摘要原文摘录（未翻译）"
            RecommendBriefKind.NATIVE -> "中文原文"
            RecommendBriefKind.NO_ABSTRACT -> "摘要缺失"
            else -> ""
        }

    val badge: String
        get() = when (sourceType.lowercase()) {
            "arxiv" -> "arXiv"
            "openalex" -> "OpenAlex"
            "crossref" -> "Crossref"
            "atom" -> "Atom"
            "rss" -> "RSS"
            else -> sourceType.ifBlank { sourceName.ifBlank { "推荐" } }
        }
}

/** 标签权重（DB v6 tag_weights） */
data class TagWeight(
    val tagName: String,
    val weight: Double,
    val lastUsedAt: Long?,
)

/** 标签权重统计输入：现有收藏条目的标签 + 已读/标星加权 */
data class ArticleTagStat(
    val tags: List<String>,
    val isRead: Boolean,
    val isStarred: Boolean,
)

/** 一键转入收藏结果 */
data class RecommendationImportOutcome(
    val article: Article?,
    val alreadyInLibrary: Boolean,
    val alreadyImported: Boolean,
)

/** Snackbar 语义类型 */
enum class MessageKind {
    SUCCESS, WARNING, ERROR, INFO
}

/** 首页筛选条/更多菜单需要的数量统计 */
data class LibraryCounts(
    val total: Int = 0,
    val unread: Int = 0,
    val starred: Int = 0,
    val folderCounts: Map<Long, Int> = emptyMap(),
)

/** 高级设置页展示的数据库统计 */
data class LibraryStats(
    val totalArticles: Int = 0,
    val unreadArticles: Int = 0,
    val readArticles: Int = 0,
    val starredArticles: Int = 0,
    val folders: Int = 0,
    val coverFiles: Int = 0,
    val coverBytes: Long = 0L,
    val databaseBytes: Long = 0L,
    val readingAids: Int = 0,
    val summaries: Int = 0,
    /** DB v9：全部划线高亮与批注逻辑记录数 */
    val annotations: Int = 0,
)

/** 删除快照，用于 Snackbar「撤销」恢复 */
data class DeletedArticle(
    val article: Article,
    val readAt: Long?,
    /** DB v9：随文章级联删除前的批注快照，撤销时原样恢复 */
    val annotations: List<ArticleAnnotation> = emptyList(),
    /** DB v9：离线正文快照元数据，撤销时文件受保护并在恢复后重插行 */
    val snapshot: ArticleSnapshot? = null,
)

/** 清空全部数据结果：封面文件清理失败不再静默吞掉 */
data class ClearOutcome(
    val coverFailures: Int = 0,
    val coverError: String? = null,
    /** 本地导入的 PDF / Word 文档文件删除失败数 */
    val documentFailures: Int = 0,
)

/** 撤销恢复结果：已恢复 / 因清空代次变化失效 / 同链接已存在 / 无此快照 / 事务失败（可重试） */
enum class RestoreOutcome {
    RESTORED, STALE, EXISTS, MISSING, FAILED
}

/** 删除并登记撤销快照的结果（token 与该文章） */
data class UndoDeleteResult(
    val token: Long,
    val article: Article,
)

data class ParsedArticle(
    val url: String,
    val title: String,
    val account: String,
    val publishTime: Long?,
    val coverUrl: String?,
    val bodyText: String,
    val metaDescription: String,
)

data class AiConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
) {
    val isReady: Boolean
        get() = baseUrl.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank()
}

sealed class AddResult {
    data class Added(val article: Article, val fetchFailed: Boolean, val aiWarning: String? = null) : AddResult()
    data class Exists(val article: Article) : AddResult()
    data class Error(val message: String) : AddResult()
}

data class ModelListResult(
    val models: List<String> = emptyList(),
    val error: String? = null,
)

data class ImportResult(
    val importedArticles: Int,
    val importedFolders: Int,
    val skippedArticles: Int,
    val importedAnnotations: Int = 0,
    val skippedAnnotations: Int = 0,
    val conflictedAnnotations: Int = 0,
)
