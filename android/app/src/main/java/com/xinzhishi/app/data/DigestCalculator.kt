package com.xinzhishi.app.data

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** 定期汇总类型：周报 / 月报 */
enum class DigestType(val key: String, val label: String) {
    WEEKLY("weekly", "周报"),
    MONTHLY("monthly", "月报"),
}

data class HotTag(
    val tag: String,
    val count: Int,
)

/** 定期阅读汇总（纯计算结果，UI 与单测共用） */
data class DigestData(
    val type: DigestType,
    val year: Int,
    val weekOfYear: Int,
    val month: Int,
    val startMs: Long,
    val endMs: Long,
    val label: String,
    val rangeLabel: String,
    val articles: List<Article>,
    val totalCount: Int,
    val readCount: Int,
    val starredCount: Int,
    val hotTags: List<HotTag>,
    val highlights: List<Article>,
    val localSummary: String,
) {
    /** 用于 SQLite summaries 表的缓存键：周报 month=0，月报 week_of_year=0（避免 UNIQUE 中 NULL 失效） */
    val weekKey: Int get() = if (type == DigestType.WEEKLY) weekOfYear else 0
    val monthKey: Int get() = if (type == DigestType.MONTHLY) month else 0

    /** 文章集合/状态指纹：任何相关文章增删、已读/星标、标题/标签/文件夹变化都会改变指纹 */
    val contentFingerprint: String get() = DigestCalculator.fingerprint(this)
}

/** summaries 表读取/写入记录 */
data class DigestRecord(
    val summaryType: String,
    val year: Int,
    val weekOfYear: Int,
    val month: Int,
    val articleCount: Int,
    val readCount: Int,
    val starredCount: Int,
    val hotTagsJson: String,
    val generatedSummary: String,
    val generatedAt: Long,
    val contentFingerprint: String = "",
)

object DigestCalculator {
    val DEFAULT_ZONE: TimeZone get() = TimeZone.getTimeZone("Asia/Shanghai")

    fun compute(
        articles: List<Article>,
        type: DigestType,
        now: Long,
        zone: TimeZone = DEFAULT_ZONE,
    ): DigestData {
        val (start, end) = when (type) {
            DigestType.WEEKLY -> weekWindow(now, zone)
            DigestType.MONTHLY -> monthWindow(now, zone)
        }
        val cal = calendar(zone).apply { timeInMillis = if (type == DigestType.WEEKLY) start else now }
        val year = cal.get(Calendar.YEAR)
        val weekOfYear = if (type == DigestType.WEEKLY) cal.get(Calendar.WEEK_OF_YEAR) else 0
        val month = if (type == DigestType.MONTHLY) cal.get(Calendar.MONTH) + 1 else 0

        val inPeriod = articles
            .filter { it.createdAt >= start && it.createdAt < end }
            .sortedWith(compareByDescending<Article> { it.isStarred }.thenByDescending { it.createdAt }.thenByDescending { it.id })

        val total = inPeriod.size
        val read = inPeriod.count { it.isRead }
        val starred = inPeriod.count { it.isStarred }

        val tagCounts = HashMap<String, Int>()
        for (a in inPeriod) {
            for (t in a.tags) {
                val tag = t.trim()
                if (tag.isNotEmpty()) tagCounts[tag] = (tagCounts[tag] ?: 0) + 1
            }
        }
        val hotTags = tagCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(6)
            .map { HotTag(it.key, it.value) }

        val highlights = inPeriod.take(3)
        val rangeLabel = when (type) {
            DigestType.WEEKLY -> "${formatMonthDay(start, zone)}–${formatMonthDay(end - 1, zone)}"
            DigestType.MONTHLY -> "第${month}月"
        }
        val label = when (type) {
            DigestType.WEEKLY -> "第 $weekOfYear 周（$rangeLabel）"
            DigestType.MONTHLY -> "${year}年${month}月"
        }
        return DigestData(
            type = type,
            year = year,
            weekOfYear = weekOfYear,
            month = month,
            startMs = start,
            endMs = end,
            label = label,
            rangeLabel = rangeLabel,
            articles = inPeriod,
            totalCount = total,
            readCount = read,
            starredCount = starred,
            hotTags = hotTags,
            highlights = highlights,
            localSummary = buildLocalSummary(type, total, read, starred, hotTags),
        )
    }

    fun weekWindow(now: Long, zone: TimeZone = DEFAULT_ZONE): Pair<Long, Long> {
        val cal = calendar(zone).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        // Calendar.DAY_OF_WEEK: Sunday=1, Monday=2 ... Saturday=7
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val daysFromMonday = (dow + 5) % 7
        cal.add(Calendar.DAY_OF_YEAR, -daysFromMonday)
        val start = cal.timeInMillis
        cal.add(Calendar.DAY_OF_YEAR, 7)
        return start to cal.timeInMillis
    }

    fun monthWindow(now: Long, zone: TimeZone = DEFAULT_ZONE): Pair<Long, Long> {
        val cal = calendar(zone).apply {
            timeInMillis = now
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis
        cal.add(Calendar.MONTH, 1)
        return start to cal.timeInMillis
    }

    fun buildLocalSummary(
        type: DigestType,
        total: Int,
        read: Int,
        starred: Int,
        hotTags: List<HotTag>,
    ): String {
        val period = if (type == DigestType.WEEKLY) "本周" else "本月"
        if (total == 0) {
            return "${period}还没有新的收藏。去微信复制文章链接，或用系统分享把文章发给「微信公众号科研」即可自动收藏。"
        }
        val topics = hotTags.take(3).joinToString("、") { it.tag }
        return if (topics.isBlank()) {
            "${period}收藏 $total 篇，已读 $read 篇，星标 $starred 篇。添加标签后可以在这里看到关注主题的变化。"
        } else {
            "${period}收藏 $total 篇，已读 $read 篇，星标 $starred 篇；关注集中在 $topics 等主题。"
        }
    }

    /**
     * 定期汇总内容指纹（SHA-256 hex）：
     * 覆盖汇总类型/周期、统计数与周期内每篇文章的 id/已读/星标/文件夹/标题/标签（按 id 排序保证确定性）。
     * 文章变动后指纹变化 → 旧 AI 总结缓存自动失效，需要重新生成。
     */
    fun fingerprint(digest: DigestData): String {
        val sb = StringBuilder()
        sb.append(digest.type.key).append('|')
            .append(digest.year).append('|')
            .append(digest.weekKey).append('|')
            .append(digest.monthKey).append('|')
            .append(digest.totalCount).append('|')
            .append(digest.readCount).append('|')
            .append(digest.starredCount).append('|')
        for (a in digest.articles.sortedBy { it.id }) {
            sb.append(a.id).append(',')
                .append(if (a.isRead) 1 else 0).append(',')
                .append(if (a.isStarred) 1 else 0).append(',')
                .append(a.folderId).append(',')
                .append(a.title).append(',')
                .append(a.tags.joinToString("\u001F"))
                .append(';')
        }
        return UpdatePolicy.sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
    }

    /** AI 总结缓存是否仍与当前文章集合匹配（旧版本空指纹记录视为失效，需重建） */
    fun isRecordValid(record: DigestRecord?, digest: DigestData): Boolean {
        if (record == null) return false
        if (record.contentFingerprint.isBlank()) return false
        return record.contentFingerprint == digest.contentFingerprint
    }

    fun encodeHotTags(tags: List<HotTag>): String =
        tags.joinToString(prefix = "[", postfix = "]", separator = ",") {
            "{\"tag\":${ReadingAidCodec.jsonString(it.tag)},\"count\":${it.count}}"
        }

    fun decodeHotTags(raw: String?): List<HotTag> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = MiniJson.parse(raw) as? List<*> ?: return emptyList()
            arr.mapNotNull { item ->
                val map = item as? Map<*, *> ?: return@mapNotNull null
                val tag = (map["tag"] as? String)?.trim().orEmpty()
                val count = (map["count"] as? Number)?.toInt() ?: 0
                if (tag.isEmpty() || count <= 0) null else HotTag(tag, count)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun formatMonthDay(timestamp: Long, zone: TimeZone): String {
        val cal = calendar(zone).apply { timeInMillis = timestamp }
        return String.format(
            Locale.CHINA,
            "%02d.%02d",
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH),
        )
    }

    private fun calendar(zone: TimeZone): Calendar = Calendar.getInstance(zone, Locale.CHINA).apply {
        firstDayOfWeek = Calendar.MONDAY
        minimalDaysInFirstWeek = 4
    }
}
