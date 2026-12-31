package com.xinzhishi.app.data

import org.junit.Assert.*
import org.junit.Test

class RecommendZhTest {
    private val rec = Recommendation(0, 1, "id", "A short report", "", "https://example.org/", null,
        emptyList(), null, false, false, false, 1, "arXiv", "arxiv")

    @Test fun nativeAndUnknown() {
        val native = RecommendZh.enrich(
            rec.copy(title = "锂硫电池新进展", description = "锂硫电池研究取得新进展，研究人员通过原位表征揭示了多硫化物穿梭机理并提升了循环稳定性。"),
        )
        assertEquals("zh", native.lang)
        assertEquals(native.title, native.titleZh)
        assertEquals(native.description, native.summaryZh)
        assertEquals(RecommendZhKind.NATIVE, native.zhKind)
        assertEquals(RecommendBriefKind.NATIVE, native.briefKind)
        assertTrue(native.briefContent!!.contains("锂硫电池研究取得新进展"))
        assertNull(native.briefPurpose)

        val unknown = RecommendZh.enrich(rec)
        // 不再生成「导读：…」伪标题与元数据拼接
        assertNull(unknown.titleZh)
        assertNull(unknown.summaryZh)
        assertEquals("A short report", unknown.displayZhTitle)
        assertEquals(RecommendZhKind.RULE, unknown.zhKind)
        assertEquals(RecommendBriefKind.NO_ABSTRACT, unknown.briefKind)
        assertEquals(RecommendBrief.NO_ABSTRACT_CONTENT, unknown.briefContent)
        assertNull(unknown.briefPurpose)
        assertEquals("title:ashortreport", unknown.dedupeKey)
        assertEquals("arXiv", unknown.badge)
        assertTrue(unknown.matchTags.isEmpty())
    }

    @Test fun unitsAndGuide() {
        val text = "1140 mAh g⁻¹, 900 mAh/g after 300 cycles at 0.5 C, 91.2%, −0.42 eV, 298 K, 25 °C"
        assertEquals(8, RecommendZh.numbers(text).size)
        assertEquals(listOf("1.2 mS cm⁻¹"), RecommendZh.numbers("1.2 mS cm⁻¹"))
        val article = RecommendZh.enrich(rec.copy(title = "Lithium–sulfur batteries and polysulfides", description = text))
        // 真实标题保留、无「导读：」伪标题、无「数值：」元数据行
        assertNull(article.titleZh)
        assertNull(article.summaryZh)
        assertEquals("Lithium–sulfur batteries and polysulfides", article.displayZhTitle)
        assertEquals(RecommendZhKind.RULE, article.zhKind)
        assertEquals("en", article.lang)
        assertTrue(article.briefVersion == RecommendBrief.VERSION)
        assertTrue(article.briefContent!!.contains("900 mAh/g"))
        assertFalse(article.briefContent!!.contains("数值："))
        assertFalse(article.briefContent!!.contains("导读："))
        assertNull(article.briefPurpose)
    }

    @Test fun extractWithLongAbstractKeepsPurposeAndRealTitle() {
        val abstract = "Lithium sulfur batteries suffer from polysulfide shuttling. " +
            "However, the underlying mechanism remains unclear. " +
            "Herein, we develop a single-atom catalyst to address polysulfide shuttling in lithium sulfur cathodes. " +
            "The cell delivers 1280 mAh g-1 at 0.5 C and retains 91.5% capacity after 500 cycles."
        val article = RecommendZh.enrich(
            rec.copy(
                externalId = "http://arxiv.org/abs/2612.12345v2",
                title = "Single-atom catalyst for lithium sulfur batteries",
                description = abstract,
            ),
        )
        assertEquals("Single-atom catalyst for lithium sulfur batteries", article.displayZhTitle)
        assertNull(article.titleZh)
        assertEquals(RecommendBriefKind.EXTRACT, article.briefKind)
        assertEquals("arxiv:2612.12345", article.dedupeKey)
        assertTrue(article.briefContent!!.contains("Herein, we develop a single-atom catalyst"))
        assertTrue(article.briefContent!!.contains("retains 91.5% capacity"))
        assertTrue(article.briefPurpose!!.contains("remains unclear"))
        // 提取内容/目的逐字来自原摘要子串
        val sentence = article.briefPurpose!!
        assertTrue(abstract.contains(sentence.removeSuffix("…")))
    }

    @Test fun scoresRespectWeightsAndFreshness() {
        val title = rec.copy(title = "battery", matchTags = listOf("battery"))
        val abstract = title.copy(title = "Example", description = "battery", externalId = "b")
        val newer = title.copy(externalId = "c", publishedAt = 86_400_000)
        val ranked = RecommendZh.rank(listOf(abstract, title, newer), mapOf("battery" to 2.0), 86_400_000)
        assertEquals(listOf(newer, title, abstract), ranked)
    }
}
