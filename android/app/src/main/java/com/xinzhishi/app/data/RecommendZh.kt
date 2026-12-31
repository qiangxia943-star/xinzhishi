package com.xinzhishi.app.data

object RecommendZh {
    private val measurements = Regex(
        """(?<![\w.])[+−-]?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?\s*(?:mAh\s*(?:/\s*g|g\s*\^?[−⁻-][1¹])|mS\s*(?:/\s*cm|cm\s*\^?[−⁻-][1¹])|cycles?|°\s*C|℃|eV|K|C|[%％])(?![a-zA-Z0-9])""",
        RegexOption.IGNORE_CASE,
    )

    fun detectLang(title: String, description: String): String {
        val text = title.ifBlank { description }
        val chinese = text.count { it in '\u3400'..'\u9fff' }
        val letters = text.count(Char::isLetter)
        return if (chinese > 0 && (chinese * 4 >= letters ||
                (chinese >= 2 && description.count { it in '一'..'龥' } * 3 > description.length))) "zh" else "en"
    }

    fun numbers(text: String): List<String> = measurements.findAll(text).map {
        it.value.replace(Regex("\\s*cycles?", RegexOption.IGNORE_CASE), " 次循环")
    }.distinct().take(8).toList()

    fun enrich(rec: Recommendation): Recommendation {
        val lang = detectLang(rec.title, rec.description)
        val dedupeKey = rec.dedupeKey ?: RecommendBrief.computeDedupeKey(rec.title, rec.externalId, rec.url)
        if (lang == "zh") {
            val brief = RecommendBrief.local(rec.copy(lang = lang))
            return rec.copy(
                titleZh = rec.title,
                summaryZh = rec.description,
                zhKind = RecommendZhKind.NATIVE,
                lang = lang,
                briefContent = brief.content,
                briefPurpose = brief.purpose,
                briefKind = brief.kind,
                briefVersion = RecommendBrief.VERSION,
                dedupeKey = dedupeKey,
            )
        }
        // 英文源：不再生成「导读：…」伪标题与元数据拼接；真实原标题保留，本地 brief 为摘要原文摘录。
        val base = rec.copy(
            titleZh = null,
            summaryZh = null,
            zhKind = RecommendZhKind.RULE,
            lang = lang,
            dedupeKey = dedupeKey,
        )
        val brief = RecommendBrief.local(base)
        return base.copy(
            briefContent = brief.content,
            briefPurpose = brief.purpose,
            briefKind = brief.kind,
            briefVersion = RecommendBrief.VERSION,
        )
    }

    fun rank(items: List<Recommendation>, weights: Map<String, Double>, now: Long): List<Recommendation> {
        val scores = items.associate { rec ->
            fun weight(text: String) = FeedParser.matchTags(text, rec.matchTags).sumOf { weights[it] ?: 1.0 }
            val days = (now - (rec.publishedAt ?: rec.createdAt)).coerceAtLeast(0L) / 86_400_000.0
            val score = weight(rec.title) * 3.0 + weight(rec.description) * 1.5 + 1.0 / (1.0 + days)
            rec.externalId to score
        }
        return items.sortedByDescending { scores[it.externalId] }
    }

    /** Invalid/missing IDs stay on the local guide. Never shift subsequent translations by position. */
    fun translations(response: String, count: Int): Map<Int, String> {
        if (response.length > 65_536) return emptyMap()
        val text = response.trim().removePrefix("```json").removeSuffix("```").trim()
        val array = FeedParser.parseJson(text.toByteArray()) as? List<*> ?: return emptyMap()
        val result = mutableMapOf<Int, String>()
        val seen = mutableSetOf<Int>()
        for (entry in array) {
            val row = entry as? Map<*, *> ?: continue
            val id = (row["id"] as? Long)?.takeIf { it in 0L until count.toLong() }?.toInt() ?: continue
            if (!seen.add(id)) {
                result.remove(id)
                continue
            }
            val title = (row["titleZh"] as? String)?.trim() ?: continue
            if (title.length in 2..400 && detectLang(title, "") == "zh") result[id] = title
        }
        return result
    }
}
