package com.xinzhishi.app.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** 对外分享 / 导出格式（区别于全库 JSON 备份） */
enum class ExportFormat(val label: String, val extension: String, val mimeType: String) {
    // Markdown 以 text/plain 分享：微信 / 短信 / 邮件等常见系统分享目标普遍支持，文件扩展名仍为 .md
    MARKDOWN("Markdown (.md)", "md", "text/plain"),
    HTML("HTML (.html)", "html", "text/html"),
    PDF("PDF (.pdf)", "pdf", "application/pdf"),
    CARD_PNG("分享长图 PNG (.png)", "png", "image/png"),
}

/**
 * 导出隐私选项：
 * - includeNotes：是否包含个人笔记 / 摘要（对应 articles.summary；关闭后所有格式都不输出该字段）；
 * - hideOriginalLink：是否隐藏原始链接（关闭后所有格式都不输出 URL / href）。
 * - includeAnnotations：是否包含划线高亮与批注（默认关闭；关闭个人笔记时强制联动关闭）。
 */
data class ExportOptions(
    val includeNotes: Boolean = true,
    val hideOriginalLink: Boolean = false,
    val includeAnnotations: Boolean = false,
) {
    val effectiveIncludeAnnotations: Boolean
        get() = includeNotes && includeAnnotations
}

/** 导出用批注视图（仅逻辑记录；located=false 时保留摘录与批注并标注未定位）。 */
data class ExportAnnotation(
    val quote: String,
    val colorName: String,
    val colorKey: String,
    val note: String?,
    val located: Boolean,
    val status: ExportAnnotationStatus = if (located) {
        ExportAnnotationStatus.LOCATED
    } else {
        ExportAnnotationStatus.UNRESOLVED
    },
)

data class ExportArticleContent(
    val articleId: Long,
    val title: String,
    val typeLabel: String,
    val source: String,
    val timeText: String,
    val tags: List<String>,
    val link: String?,
    val notes: String?,
    val aiSummary: String?,
    val aiKeyPoints: List<String>,
    val progressText: String?,
    val notice: String?,
    val footerBrand: String,
    val exportedAtText: String,
    val exportedAtMillis: Long,
    /** 仅当 includeNotes && includeAnnotations 时非空；MD/HTML/PDF 输出该区块，PNG 永不输出正文。 */
    val annotations: List<ExportAnnotation> = emptyList(),
)

data class ExportDigestItem(
    val title: String,
    val meta: String,
    val tags: List<String>,
    val note: String?,
    val link: String?,
)

data class ExportDigestContent(
    val title: String,
    val typeLabel: String,
    val label: String,
    val stats: List<Pair<String, String>>,
    val hotTags: List<String>,
    val localSummary: String,
    val aiSummary: String?,
    val items: List<ExportDigestItem>,
    val footerBrand: String,
    val exportedAtText: String,
    val exportedAtMillis: Long,
)

/** 多选导出内容（选中多条资料，统一复用单篇脱敏后的内容模型） */
data class ExportMultiContent(
    val title: String,
    val typeLabel: String,
    val stats: List<Pair<String, String>>,
    val items: List<ExportArticleContent>,
    val notice: String,
    val footerBrand: String,
    val exportedAtText: String,
    val exportedAtMillis: Long,
)

/**
 * 导出内容模型构建（纯 Kotlin，可 JVM 单测）：
 * 所有格式（Markdown / HTML / PDF / 分享长图）共用同一份已按隐私选项脱敏的内容，
 * 保证「包含个人笔记」「隐藏原始链接」两个开关在所有格式上一致生效。
 */
object ExportContentBuilder {
    const val BRAND = "微信公众号科研"

    fun formatDateTime(timestamp: Long, zone: TimeZone = DigestCalculator.DEFAULT_ZONE): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        fmt.timeZone = zone
        return fmt.format(Date(timestamp))
    }

    fun articleSource(article: Article): String {
        val account = article.account.trim()
        if (account.isNotEmpty()) return account
        return when (article.itemTypeEnum) {
            ItemType.ARTICLE -> "mp.weixin.qq.com"
            ItemType.PDF, ItemType.WORD -> "本地文件"
            ItemType.VIDEO -> VideoUrlPolicy.platformOf(article.url)?.label ?: "视频平台"
        }
    }

    fun articleTitle(article: Article): String =
        article.title.trim().ifBlank { article.itemTypeEnum.label }

    fun articleProgressText(article: Article): String? = when (article.itemTypeEnum) {
        ItemType.PDF -> {
            val total = ItemProgressPolicy.pdfPageCount(article)
            if (article.progressPage <= 0) null
            else "阅读进度：${PdfProgressPolicy.pageLabel(article.progressPage, total)}（${PdfProgressPolicy.percentFromPage(article.progressPage, total)}%）"
        }
        ItemType.VIDEO -> {
            val s = article.progressSeconds
            if (s <= 0) null else "观看进度：上次看到 ${VideoTimePolicy.format(s)}"
        }
        ItemType.ARTICLE, ItemType.WORD -> {
            val label = ReadingProgressPolicy.compactLabel(article.progressPercent)
            if (label == null) null else "阅读进度：$label"
        }
    }

    private fun articleNotice(type: ItemType): String = when (type) {
        ItemType.ARTICLE -> "对外分享导出仅包含资料信息、摘要、AI 提炼要点与所选的划线批注，不包含完整原文正文或离线正文快照。"
        ItemType.PDF, ItemType.WORD -> "本地导入的${type.label}：导出仅包含资料信息、摘要与 AI 提炼要点，不包含原始文件正文。"
        ItemType.VIDEO -> "视频内容由原平台提供，本应用仅保存视频链接与已抓取元信息，不包含视频文件或字幕。"
    }

    fun annotationsForExport(
        annotations: List<ArticleAnnotation>,
        options: ExportOptions,
        resolution: Map<String, ExportAnnotationStatus>? = null,
    ): List<ExportAnnotation> {
        if (!options.effectiveIncludeAnnotations || annotations.isEmpty()) return emptyList()
        val statusByUuid: Map<String, ExportAnnotationStatus> = resolution ?: annotations.associate { ann ->
            ann.uuid to if (ann.hasStoredRange) ExportAnnotationStatus.LOCATED else ExportAnnotationStatus.UNRESOLVED
        }
        val sorted = if (resolution != null) {
            HighlightAnchorEngine.sortForExport(
                annotations,
                statusByUuid.filterValues { it == ExportAnnotationStatus.LOCATED }.keys,
            )
        } else {
            HighlightAnchorEngine.sortForExport(annotations)
        }
        return sorted.map { ann ->
            val color = ann.colorEnum
            val status = statusByUuid[ann.uuid] ?: ExportAnnotationStatus.UNKNOWN
            ExportAnnotation(
                quote = ann.quote,
                colorName = color.label,
                colorKey = color.key,
                note = ann.note.trim().takeIf { it.isNotEmpty() },
                located = status == ExportAnnotationStatus.LOCATED,
                status = status,
            )
        }
    }

    fun article(
        article: Article,
        preview: ReadingAidPreview?,
        options: ExportOptions,
        exportedAt: Long = System.currentTimeMillis(),
        zone: TimeZone = DigestCalculator.DEFAULT_ZONE,
        annotations: List<ArticleAnnotation> = emptyList(),
        annotationResolution: Map<String, ExportAnnotationStatus>? = null,
    ): ExportArticleContent {
        val type = article.itemTypeEnum
        val link = if (options.hideOriginalLink) null else HtmlSafety.safeHttpUrl(article.url)
        val notes = if (options.includeNotes) article.summary.trim().takeIf { it.isNotEmpty() } else null
        val aiSummary = preview?.summary?.trim()?.takeIf { it.isNotEmpty() }
        val aiPoints = preview?.keyPoints.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
        return ExportArticleContent(
            articleId = article.id,
            title = articleTitle(article),
            typeLabel = type.label,
            source = articleSource(article),
            timeText = formatDateTime(article.publishTime ?: article.createdAt, zone),
            tags = article.tags.map { it.trim() }.filter { it.isNotEmpty() },
            link = link,
            notes = notes,
            aiSummary = aiSummary,
            aiKeyPoints = aiPoints,
            progressText = articleProgressText(article),
            notice = articleNotice(type),
            footerBrand = BRAND,
            exportedAtText = formatDateTime(exportedAt, zone),
            exportedAtMillis = exportedAt,
            annotations = annotationsForExport(annotations, options, annotationResolution),
        )
    }

    fun digest(
        digest: DigestData,
        aiSummary: String?,
        options: ExportOptions,
        exportedAt: Long = System.currentTimeMillis(),
        zone: TimeZone = DigestCalculator.DEFAULT_ZONE,
    ): ExportDigestContent {
        val title = "阅读${digest.type.label} · ${digest.label}"
        val stats = listOf(
            "收藏" to digest.totalCount.toString(),
            "已读" to digest.readCount.toString(),
            "星标" to digest.starredCount.toString(),
        )
        val items = digest.articles.map { a ->
            val type = a.itemTypeEnum
            val meta = buildString {
                append(articleSource(a))
                append(" · ")
                append(formatDateTime(a.publishTime ?: a.createdAt, zone))
                append(" · ")
                append(type.label)
                if (a.isStarred) append(" · ★ 星标")
            }
            ExportDigestItem(
                title = articleTitle(a),
                meta = meta,
                tags = a.tags.map { it.trim() }.filter { it.isNotEmpty() },
                note = if (options.includeNotes) a.summary.trim().takeIf { it.isNotEmpty() } else null,
                link = if (options.hideOriginalLink) null else HtmlSafety.safeHttpUrl(a.url),
            )
        }
        return ExportDigestContent(
            title = title,
            typeLabel = digest.type.label,
            label = digest.label,
            stats = stats,
            hotTags = digest.hotTags.map { "#${it.tag} · ${it.count}" },
            localSummary = digest.localSummary,
            aiSummary = aiSummary?.trim()?.takeIf { it.isNotEmpty() },
            items = items,
            footerBrand = BRAND,
            exportedAtText = formatDateTime(exportedAt, zone),
            exportedAtMillis = exportedAt,
        )
    }

    /**
     * 多选导出：逐篇调用 [article]（同一 ExportOptions 脱敏），再汇总统计与列表；
     * 隐私开关（个人笔记/摘要、原始链接）对所有选中条目在 4 种格式一致生效。
     */
    fun multi(
        articles: List<Article>,
        previews: Map<Long, ReadingAidPreview?>,
        options: ExportOptions,
        exportedAt: Long = System.currentTimeMillis(),
        zone: TimeZone = DigestCalculator.DEFAULT_ZONE,
        annotationsByArticle: Map<Long, List<ArticleAnnotation>> = emptyMap(),
        annotationResolution: Map<String, ExportAnnotationStatus>? = null,
    ): ExportMultiContent {
        val items = articles.map { a ->
            article(
                a, previews[a.id], options, exportedAt, zone,
                annotationsByArticle[a.id].orEmpty(), annotationResolution,
            )
        }
        val pdfCount = articles.count { it.itemTypeEnum == ItemType.PDF }
        val wordCount = articles.count { it.itemTypeEnum == ItemType.WORD }
        val videoCount = articles.count { it.itemTypeEnum == ItemType.VIDEO }
        val articleCount = articles.count { it.itemTypeEnum == ItemType.ARTICLE }
        val stats = listOf(
            "资料数" to articles.size.toString(),
            "PDF" to pdfCount.toString(),
            "Word" to wordCount.toString(),
            "视频" to videoCount.toString(),
            "图文" to articleCount.toString(),
        )
        return ExportMultiContent(
            title = "多选导出 · ${articles.size} 篇资料",
            typeLabel = "多选导出",
            stats = stats,
            items = items,
            notice = "以上为多选导出内容，仅包含应用内保存的摘要/笔记、标签、AI 提炼要点、元信息与所选的划线批注，不包含公众号原文全文或 PDF/Word 原始文件正文。",
            footerBrand = BRAND,
            exportedAtText = formatDateTime(exportedAt, zone),
            exportedAtMillis = exportedAt,
        )
    }
}

/** Markdown 导出（纯 Kotlin，可 JVM 单测；所有隐私脱敏在内容模型阶段完成） */
object ExportMarkdownRenderer {
    private const val MD_SPECIAL = "\\*_[]<>|#`"

    /** 行内 Markdown 控制符转义（全部字段防原生 HTML / 链接 / 图片语法注入）。 */
    internal fun escapeMdInline(raw: String): String {
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        return lines.joinToString(" / ") { line ->
            val sb = StringBuilder(line.length + 8)
            for (ch in line) {
                if (ch == '\\' || MD_SPECIAL.indexOf(ch) >= 0) sb.append('\\')
                sb.append(ch)
            }
            sb.toString()
        }
    }

    private fun appendAnnotations(c: ExportArticleContent, sb: StringBuilder, headingLevel: String) {
        if (c.annotations.isEmpty()) return
        sb.append(headingLevel).append(" 划线高亮与批注（").append(c.annotations.size).append("）\n\n")
        for (a in c.annotations) {
            val quoteLines = a.quote.replace("\r\n", "\n").replace('\r', '\n').split('\n')
            for (line in quoteLines) {
                val sbLine = StringBuilder(line.length + 8)
                for (ch in line) {
                    if (ch == '\\' || MD_SPECIAL.indexOf(ch) >= 0) sbLine.append('\\')
                    sbLine.append(ch)
                }
                sb.append("> ").append(sbLine).append('\n')
            }
            sb.append('\n').append("- 颜色：").append(a.colorName)
            a.note?.let { sb.append(" · 批注：").append(escapeMdInline(it)) }
            appendAnnotationLocation(sb, a)
            sb.append("\n\n")
        }
    }

    private fun appendAnnotationLocation(sb: StringBuilder, a: ExportAnnotation) {
        when (a.status) {
            ExportAnnotationStatus.LOCATED -> Unit
            ExportAnnotationStatus.UNRESOLVED -> sb.append(" · 位置：原文已变化，暂无法定位")
            ExportAnnotationStatus.UNKNOWN -> sb.append(" · 位置：未核验（缺少可用离线正文）")
        }
    }

    fun article(c: ExportArticleContent): String = buildString {
        append("# ").append(c.title).append("\n\n")
        append("- **类型**：").append(c.typeLabel).append('\n')
        append("- **来源**：").append(c.source).append('\n')
        append("- **时间**：").append(c.timeText).append('\n')
        if (c.tags.isNotEmpty()) {
            append("- **标签**：").append(c.tags.joinToString(" ") { "#$it" }).append('\n')
        }
        c.link?.let { append("- **链接**：<").append(it).append(">\n") }
        c.progressText?.let { append("- **进度**：").append(it.removePrefix("阅读进度：").removePrefix("观看进度：")).append('\n') }
        append("\n")
        if (!c.aiSummary.isNullOrBlank()) {
            append("## AI 摘要\n\n").append(c.aiSummary).append("\n\n")
        }
        if (c.aiKeyPoints.isNotEmpty()) {
            append("## AI 提炼要点\n\n")
            c.aiKeyPoints.forEachIndexed { i, point -> append(i + 1).append(". ").append(point).append('\n') }
            append("\n")
        }
        if (!c.notes.isNullOrBlank()) {
            append("## 摘要 / 个人笔记\n\n").append(c.notes).append("\n\n")
        }
        appendAnnotations(c, this, "##")
        c.notice?.let { append("> ").append(it).append("\n\n") }
        append("---\n\n")
        append("*").append(c.footerBrand).append(" · 导出于 ").append(c.exportedAtText).append("*\n")
    }

    fun digest(c: ExportDigestContent): String = buildString {
        append("# ").append(c.title).append("\n\n")
        append("> ").append(c.stats.joinToString(" · ") { "${it.first} ${it.second}" }).append("\n\n")
        append("## 热门话题\n\n")
        if (c.hotTags.isEmpty()) append("暂无标签\n\n") else append(c.hotTags.joinToString("  ") ).append("\n\n")
        append("## 本期总结\n\n").append(c.localSummary).append("\n\n")
        if (!c.aiSummary.isNullOrBlank()) {
            append("## AI 总结\n\n").append(c.aiSummary).append("\n\n")
        }
        append("## 收藏文章（").append(c.items.size).append(" 篇）\n\n")
        if (c.items.isEmpty()) {
            append("本周期内没有收藏。\n\n")
        } else {
            c.items.forEachIndexed { i, item ->
                append("### ").append(i + 1).append(". ").append(item.title).append("\n\n")
                append("- ").append(item.meta).append('\n')
                if (item.tags.isNotEmpty()) {
                    append("- 标签：").append(item.tags.joinToString(" ") { "#$it" }).append('\n')
                }
                item.link?.let { append("- 链接：<").append(it).append(">\n") }
                item.note?.let { append("\n").append(it).append('\n') }
                append("\n")
            }
        }
        append("---\n\n")
        append("*").append(c.footerBrand).append(" · 导出于 ").append(c.exportedAtText).append("*\n")
    }

    fun multi(c: ExportMultiContent): String = buildString {
        append("# ").append(c.title).append("\n\n")
        append("> ").append(c.stats.joinToString(" · ") { "${it.first} ${it.second}" }).append("\n\n")
        c.items.forEachIndexed { i, item ->
            append("## ").append(i + 1).append(". ").append(item.title).append("\n\n")
            append("- **类型**：").append(item.typeLabel).append('\n')
            append("- **来源**：").append(item.source).append('\n')
            append("- **时间**：").append(item.timeText).append('\n')
            if (item.tags.isNotEmpty()) {
                append("- **标签**：").append(item.tags.joinToString(" ") { "#$it" }).append('\n')
            }
            item.link?.let { append("- **链接**：<").append(it).append(">\n") }
            item.progressText?.let {
                append("- **进度**：").append(it.removePrefix("阅读进度：").removePrefix("观看进度：")).append('\n')
            }
            append("\n")
            if (!item.aiSummary.isNullOrBlank()) {
                append("**AI 摘要**：").append(item.aiSummary).append("\n\n")
            }
            if (item.aiKeyPoints.isNotEmpty()) {
                append("**AI 提炼要点**：\n\n")
                item.aiKeyPoints.forEachIndexed { idx, point -> append(idx + 1).append(". ").append(point).append('\n') }
                append("\n")
            }
            if (!item.notes.isNullOrBlank()) {
                append("**摘要 / 个人笔记**：").append(item.notes).append("\n\n")
            }
            appendAnnotations(item, this, "##")
        }
        append("> ").append(c.notice).append("\n\n")
        append("---\n\n")
        append("*").append(c.footerBrand).append(" · 导出于 ").append(c.exportedAtText).append("*\n")
    }
}

/** 自包含 HTML 导出（纯 Kotlin，可 JVM 单测；所有字段经 HtmlSafety.escape，零外网依赖） */
object ExportHtmlRenderer {
    val STYLE = """
:root{color-scheme:light dark;--bg:#f5f7fb;--card:#ffffff;--fg:#18202e;--sub:#5b6779;--line:#e3e8f0;--accent:#0f766e;--accent-soft:#0f766e12;--chip:#0f766e14;}
@media(prefers-color-scheme:dark){:root{--bg:#0a0e1a;--card:#121a2b;--fg:#e9eef7;--sub:#98a5b9;--line:#24304a;--accent:#5eead4;--accent-soft:#5eead412;--chip:#5eead41a;}}
*{box-sizing:border-box}
html,body{margin:0;padding:0;background:var(--bg);color:var(--fg);}
body{font-family:-apple-system,BlinkMacSystemFont,"Segoe UI","PingFang SC","Noto Sans CJK SC","Microsoft YaHei",sans-serif;line-height:1.8;padding:28px 16px 44px;}
main{max-width:780px;margin:0 auto;background:var(--card);border:1px solid var(--line);border-radius:22px;padding:30px 28px 26px;box-shadow:0 12px 40px #00000012;}
.brandline{display:flex;align-items:center;gap:8px;font-size:12px;letter-spacing:.6px;color:var(--accent);font-weight:700;margin-bottom:14px;}
.brandline:before{content:"";width:8px;height:8px;border-radius:50%;background:var(--accent);}
.badge{display:inline-block;padding:2px 9px;border-radius:999px;background:var(--accent-soft);color:var(--accent);font-size:11px;font-weight:700;letter-spacing:.4px;}
h1{font-size:24px;line-height:1.4;margin:10px 0 12px;letter-spacing:-.2px;}
h2{font-size:16px;margin:26px 0 8px;color:var(--accent);display:flex;align-items:center;gap:8px;}
h2:before{content:"";width:3px;height:15px;border-radius:2px;background:var(--accent);}
h3{font-size:14px;color:var(--accent);margin:0 0 6px;letter-spacing:.4px;}
.meta{display:flex;flex-wrap:wrap;gap:6px 16px;font-size:12.5px;color:var(--sub);margin:0 0 8px;padding:0;list-style:none;}
.meta b{color:var(--fg);font-weight:600;margin-right:3px;}
.meta a{color:var(--accent);word-break:break-all;}
.tags{display:flex;flex-wrap:wrap;gap:6px;margin:10px 0 0;padding:0;list-style:none;}
.tags li{font-size:11.5px;padding:2px 9px;border-radius:999px;background:var(--chip);color:var(--accent);font-weight:600;}
.card{background:var(--accent-soft);border:1px solid var(--line);border-radius:16px;padding:14px 16px;margin-top:12px;}
.card p{margin:4px 0;font-size:14.5px;}
p{margin:8px 0;font-size:15px;white-space:pre-wrap;word-break:break-word;}
ol,ul{margin:6px 0;padding-left:22px;}
li{margin:4px 0;font-size:14.5px;}
.notice{margin-top:18px;padding:10px 12px;border-left:3px solid var(--accent);background:var(--accent-soft);border-radius:8px;font-size:12px;color:var(--sub);}
.article-item{padding:12px 0;border-bottom:1px solid var(--line);}
.article-item:last-child{border-bottom:none;}
.article-item h2{font-size:15.5px;margin:0 0 4px;color:var(--fg);display:block;}
.article-item h2:before{display:none;}
.imeta{font-size:11.5px;color:var(--sub);margin-top:2px;}
.inote{font-size:13px;color:var(--sub);margin:4px 0 0;white-space:pre-wrap;}
.stats{display:flex;flex-wrap:wrap;gap:8px;margin:12px 0;}
.stat{flex:1;min-width:88px;text-align:center;padding:10px 8px;border-radius:14px;background:var(--accent-soft);border:1px solid var(--line);}
.stat b{display:block;font-size:20px;color:var(--accent);line-height:1.25;}
.stat span{font-size:11px;color:var(--sub);}
footer{margin-top:26px;padding-top:12px;border-top:1px solid var(--line);font-size:11px;color:var(--sub);text-align:center;}
a{color:var(--accent);}
.empty{color:var(--sub);font-size:13px;}
.hl-list{list-style:none;padding:0;margin:8px 0;}
.hl-item{padding:10px 12px;border-left:3px solid var(--accent);border-radius:8px;background:var(--accent-soft);margin:8px 0;}
.hl-quote{margin:0;font-size:14.5px;white-space:pre-wrap;word-break:break-word;}
.hl-quote:before,.hl-quote:after{content:none;}
.hl-meta{font-size:11.5px;color:var(--sub);margin:4px 0 0;white-space:pre-wrap;}
.hl-note{font-size:13px;margin:4px 0 0;white-space:pre-wrap;word-break:break-word;}
""".trimIndent()

    private fun head(title: String): String = buildString {
        append("<!DOCTYPE html>\n<html lang=\"zh-CN\">\n<head>\n")
        append("<meta charset=\"UTF-8\">\n")
        append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        append("<meta name=\"generator\" content=\"微信公众号科研\">\n")
        append("<title>").append(HtmlSafety.escape(title)).append("</title>\n")
        append("<style>\n").append(STYLE).append("\n</style>\n</head>\n<body>\n<main>\n")
    }

    private fun escape(s: String): String = HtmlSafety.escape(s)

    private fun foot(brand: String, exportedAt: String): String =
        "<footer>${escape(brand)} · 导出于 ${escape(exportedAt)}</footer>\n</main>\n</body>\n</html>\n"

    private fun appendAnnotations(c: ExportArticleContent, sb: StringBuilder) {
        if (c.annotations.isEmpty()) return
        sb.append("<h2>划线高亮与批注（").append(c.annotations.size).append("）</h2>\n<ul class=\"hl-list\">\n")
        for (a in c.annotations) {
            sb.append("<li class=\"hl-item\">")
            sb.append("<blockquote class=\"hl-quote\">").append(escape(a.quote)).append("</blockquote>")
            sb.append("<p class=\"hl-meta\">颜色：").append(escape(a.colorName)).append("</p>")
            a.note?.let { sb.append("<p class=\"hl-note\">批注：").append(escape(it)).append("</p>") }
            when (a.status) {
                ExportAnnotationStatus.LOCATED -> Unit
                ExportAnnotationStatus.UNRESOLVED -> sb.append("<p class=\"hl-meta\">位置：原文已变化，暂无法定位</p>")
                ExportAnnotationStatus.UNKNOWN -> sb.append("<p class=\"hl-meta\">位置：未核验（缺少可用离线正文）</p>")
            }
            sb.append("</li>\n")
        }
        sb.append("</ul>\n")
    }

    fun article(c: ExportArticleContent): String = buildString {
        append(head(c.title))
        append("<div class=\"brandline\">").append(escape(c.footerBrand)).append("</div>\n")
        append("<span class=\"badge\">").append(escape(c.typeLabel)).append("</span>\n")
        append("<h1>").append(escape(c.title)).append("</h1>\n")
        append("<ul class=\"meta\">\n")
        append("<li><b>来源</b>").append(escape(c.source)).append("</li>\n")
        append("<li><b>时间</b>").append(escape(c.timeText)).append("</li>\n")
        c.progressText?.let { append("<li><b>进度</b>").append(escape(it.substringAfter('：', it))).append("</li>\n") }
        c.link?.let { url ->
            val href = HtmlSafety.safeHref(url)
            if (href != null) {
                append("<li><b>链接</b><a href=\"").append(href).append("\" rel=\"noopener noreferrer\">")
                    .append(escape(url)).append("</a></li>\n")
            }
        }
        append("</ul>\n")
        if (c.tags.isNotEmpty()) {
            append("<ul class=\"tags\">")
            c.tags.forEach { append("<li>#").append(escape(it)).append("</li>") }
            append("</ul>\n")
        }
        if (!c.aiSummary.isNullOrBlank()) {
            append("<div class=\"card\"><h3>AI 摘要</h3><p>").append(escape(c.aiSummary)).append("</p></div>\n")
        }
        if (c.aiKeyPoints.isNotEmpty()) {
            append("<h2>AI 提炼要点</h2>\n<ol>\n")
            c.aiKeyPoints.forEach { append("<li>").append(escape(it)).append("</li>\n") }
            append("</ol>\n")
        }
        if (!c.notes.isNullOrBlank()) {
            append("<h2>摘要 / 个人笔记</h2>\n<p>").append(escape(c.notes)).append("</p>\n")
        }
        appendAnnotations(c, this)
        c.notice?.let { append("<div class=\"notice\">").append(escape(it)).append("</div>\n") }
        append(foot(c.footerBrand, c.exportedAtText))
    }

    fun digest(c: ExportDigestContent): String = buildString {
        append(head(c.title))
        append("<div class=\"brandline\">").append(escape(c.footerBrand)).append("</div>\n")
        append("<span class=\"badge\">").append(escape(c.typeLabel)).append("</span>\n")
        append("<h1>").append(escape(c.title)).append("</h1>\n")
        append("<div class=\"stats\">")
        c.stats.forEach { (label, value) ->
            append("<div class=\"stat\"><b>").append(escape(value)).append("</b><span>").append(escape(label)).append("</span></div>")
        }
        append("</div>\n")
        append("<h2>热门话题</h2>\n")
        if (c.hotTags.isEmpty()) {
            append("<p class=\"empty\">暂无标签</p>\n")
        } else {
            append("<ul class=\"tags\">")
            c.hotTags.forEach { append("<li>").append(escape(it)).append("</li>") }
            append("</ul>\n")
        }
        append("<h2>本期总结</h2>\n<p>").append(escape(c.localSummary)).append("</p>\n")
        if (!c.aiSummary.isNullOrBlank()) {
            append("<div class=\"card\"><h3>AI 总结</h3><p>").append(escape(c.aiSummary)).append("</p></div>\n")
        }
        append("<h2>收藏文章（").append(c.items.size).append(" 篇）</h2>\n")
        if (c.items.isEmpty()) {
            append("<p class=\"empty\">本周期内没有收藏。</p>\n")
        } else {
            c.items.forEachIndexed { index, item ->
                append("<section class=\"article-item\">\n")
                append("<h2>").append(index + 1).append(". ").append(escape(item.title)).append("</h2>\n")
                append("<div class=\"imeta\">").append(escape(item.meta)).append("</div>\n")
                if (item.tags.isNotEmpty()) {
                    append("<ul class=\"tags\">")
                    item.tags.forEach { append("<li>#").append(escape(it)).append("</li>") }
                    append("</ul>\n")
                }
                item.link?.let { url ->
                    val href = HtmlSafety.safeHref(url)
                    if (href != null) {
                        append("<div class=\"imeta\"><a href=\"").append(href).append("\" rel=\"noopener noreferrer\">")
                            .append(escape(url)).append("</a></div>\n")
                    }
                }
                item.note?.let { append("<p class=\"inote\">").append(escape(it)).append("</p>\n") }
                append("</section>\n")
            }
        }
        append(foot(c.footerBrand, c.exportedAtText))
    }

    fun multi(c: ExportMultiContent): String = buildString {
        append(head(c.title))
        append("<div class=\"brandline\">").append(escape(c.footerBrand)).append("</div>\n")
        append("<span class=\"badge\">").append(escape(c.typeLabel)).append("</span>\n")
        append("<h1>").append(escape(c.title)).append("</h1>\n")
        append("<div class=\"stats\">")
        c.stats.forEach { (label, value) ->
            append("<div class=\"stat\"><b>").append(escape(value)).append("</b><span>").append(escape(label)).append("</span></div>")
        }
        append("</div>\n")
        c.items.forEachIndexed { index, item ->
            append("<section class=\"article-item\">\n")
            append("<span class=\"badge\">").append(escape(item.typeLabel)).append("</span>\n")
            append("<h2>").append(index + 1).append(". ").append(escape(item.title)).append("</h2>\n")
            append("<ul class=\"meta\">\n")
            append("<li><b>来源</b>").append(escape(item.source)).append("</li>\n")
            append("<li><b>时间</b>").append(escape(item.timeText)).append("</li>\n")
            item.progressText?.let {
                append("<li><b>进度</b>").append(escape(it.substringAfter('：', it))).append("</li>\n")
            }
            item.link?.let { url ->
                val href = HtmlSafety.safeHref(url)
                if (href != null) {
                    append("<li><b>链接</b><a href=\"").append(href).append("\" rel=\"noopener noreferrer\">")
                        .append(escape(url)).append("</a></li>\n")
                }
            }
            append("</ul>\n")
            if (item.tags.isNotEmpty()) {
                append("<ul class=\"tags\">")
                item.tags.forEach { append("<li>#").append(escape(it)).append("</li>") }
                append("</ul>\n")
            }
            if (!item.aiSummary.isNullOrBlank()) {
                append("<div class=\"card\"><h3>AI 摘要</h3><p>").append(escape(item.aiSummary)).append("</p></div>\n")
            }
            if (item.aiKeyPoints.isNotEmpty()) {
                append("<h3>AI 提炼要点</h3>\n<ol>\n")
                item.aiKeyPoints.forEach { append("<li>").append(escape(it)).append("</li>\n") }
                append("</ol>\n")
            }
            if (!item.notes.isNullOrBlank()) {
                append("<h3>摘要 / 个人笔记</h3>\n<p>").append(escape(item.notes)).append("</p>\n")
            }
            appendAnnotations(item, this)
            append("</section>\n")
        }
        append("<div class=\"notice\">").append(escape(c.notice)).append("</div>\n")
        append(foot(c.footerBrand, c.exportedAtText))
    }
}
