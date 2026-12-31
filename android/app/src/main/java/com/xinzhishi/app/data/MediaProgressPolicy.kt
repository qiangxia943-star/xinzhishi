package com.xinzhishi.app.data

import kotlin.math.roundToInt

/**
 * PDF 阅读进度策略（纯逻辑，可 JVM 单测）：
 * - 页码为 1-based，范围为 1..pageCount；越界自动夹取；
 * - 百分比 = 当前页 / 总页数（四舍五入，最后一页 = 100%）；
 * - 页面总数在 DB v5 无需新增列：写在 summary「PDF 文档 · 共 N 页 · 文件名」中，按正则可稳定回读。
 */
object PdfProgressPolicy {
    const val PAGE_COUNT_PREFIX = "PDF 文档 · 共 "
    private val PAGE_COUNT_REGEX = Regex("""共\s*(\d+)\s*页""")

    fun clampPage(page: Int, pageCount: Int): Int {
        if (pageCount <= 0) return 0
        return page.coerceIn(1, pageCount)
    }

    fun percentFromPage(page: Int, pageCount: Int): Int {
        if (pageCount <= 0) return 0
        val p = clampPage(page, pageCount)
        return (p * 100.0 / pageCount).roundToInt().coerceIn(0, 100)
    }

    /** 阅读页指示：「第 X / Y 页」 */
    fun pageLabel(page: Int, pageCount: Int): String {
        val total = pageCount.coerceAtLeast(0)
        if (total <= 0) return "第 ${page.coerceAtLeast(0)} 页"
        val p = clampPage(page, total)
        return "第 $p / $total 页"
    }

    /** 首页横条/卡片/时间线/速览抽屉紧凑进度：「P.3/5」 */
    fun compactLabel(page: Int, pageCount: Int): String? {
        if (page <= 0) return null
        val total = pageCount.coerceAtLeast(0)
        return if (total > 0) "P.${clampPage(page, total)}/$total" else "P.$page"
    }

    /** 速览抽屉详细进度：「第 3 / 5 页 · 67%」 */
    fun detailLabel(page: Int, pageCount: Int): String {
        if (page <= 0) return "尚未开始阅读"
        val total = pageCount.coerceAtLeast(0)
        if (total <= 0) return "第 $page 页"
        val p = clampPage(page, total)
        return "${pageLabel(p, total)} · ${percentFromPage(p, total)}%"
    }

    /** 打开 PDF 时恢复的页码：无记录/非法从第 1 页开始，超出总页数夹到最后一页 */
    fun restorePage(storedPage: Int, pageCount: Int): Int {
        if (pageCount <= 0) return 0
        return if (storedPage <= 0) 1 else clampPage(storedPage, pageCount)
    }

    /** 阅读页自动恢复提示：第 2 页及以后提示「已回到上次阅读第 X 页」 */
    fun restoreBannerText(page: Int, pageCount: Int): String? {
        if (page <= 1 || pageCount <= 0) return null
        return "已回到上次阅读第 ${clampPage(page, pageCount)} 页"
    }

    fun hasVisibleProgress(page: Int): Boolean = page > 0

    /** 入库 summary 格式（含总页数，便于列表/抽屉直接显示 P.x/y，无需每次打开 PDF 渲染） */
    fun pdfSummary(pageCount: Int, fileName: String): String {
        val p = pageCount.coerceAtLeast(1)
        val name = fileName.trim().ifBlank { "未命名.pdf" }
        return "PDF 文档 · 共 $p 页 · $name"
    }

    fun pageCountFromSummary(summary: String?): Int {
        val raw = summary.orEmpty()
        return PAGE_COUNT_REGEX.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 } ?: 0
    }
}

/** 统一资料类型的进度展示策略（文章 / Word 用百分比；PDF 用页码；视频用时间戳） */
object ItemProgressPolicy {
    /** PDF 真实总页数：优先 Article.pdfPageCount（来自独立元数据/本地原件缓存），legacy 条目才回退摘要解析 */
    fun pdfPageCount(article: Article): Int {
        if (article.pdfPageCount > 0) return article.pdfPageCount
        return PdfProgressPolicy.pageCountFromSummary(article.summary)
    }

    fun compactLabel(article: Article): String? = when (article.itemTypeEnum) {
        ItemType.ARTICLE, ItemType.WORD -> ReadingProgressPolicy.compactLabel(article.progressPercent)
        ItemType.PDF -> PdfProgressPolicy.compactLabel(
            article.progressPage,
            pdfPageCount(article),
        )
        ItemType.VIDEO -> VideoTimePolicy.progressLabel(article.progressSeconds)
    }

    /** 详细文案（速览抽屉进度行） */
    fun detailLabel(article: Article): String = when (article.itemTypeEnum) {
        ItemType.ARTICLE, ItemType.WORD -> ReadingProgressPolicy.detailLabel(article.progressPercent)
        ItemType.PDF -> PdfProgressPolicy.detailLabel(
            article.progressPage,
            pdfPageCount(article),
        )
        ItemType.VIDEO -> VideoTimePolicy.detailLabel(article.progressSeconds)
    }

    /** 0..100 进度条比例；视频未知总时长返回 null（不伪造进度条） */
    fun progressPercent(article: Article): Int? = when (article.itemTypeEnum) {
        ItemType.ARTICLE, ItemType.WORD -> ReadingProgressPolicy.normalize(article.progressPercent)
        ItemType.PDF -> {
            val total = pdfPageCount(article)
            if (article.progressPage <= 0) 0 else if (total > 0) PdfProgressPolicy.percentFromPage(article.progressPage, total) else 0
        }
        ItemType.VIDEO -> null
    }

    /** 是否已有任何可见进度 */
    fun hasVisibleProgress(article: Article): Boolean = when (article.itemTypeEnum) {
        ItemType.PDF -> PdfProgressPolicy.hasVisibleProgress(article.progressPage)
        ItemType.VIDEO -> article.progressSeconds > 0
        ItemType.ARTICLE, ItemType.WORD -> ReadingProgressPolicy.hasVisibleProgress(article.progressPercent)
    }

    /** 资料卡片的来源兜底文案 */
    fun sourceLabel(article: Article): String {
        val raw = article.account.trim()
        if (raw.isNotEmpty()) return raw
        return when (article.itemTypeEnum) {
            ItemType.ARTICLE -> "mp.weixin.qq.com"
            ItemType.PDF, ItemType.WORD -> "本地文件"
            ItemType.VIDEO -> VideoUrlPolicy.platformOf(article.url)?.label ?: "视频平台"
        }
    }

    fun titleFallback(article: Article): String = when (article.itemTypeEnum) {
        ItemType.ARTICLE -> "微信公众号文章"
        ItemType.PDF -> "PDF 文档"
        ItemType.WORD -> "Word 文档"
        ItemType.VIDEO -> "视频"
    }
}
