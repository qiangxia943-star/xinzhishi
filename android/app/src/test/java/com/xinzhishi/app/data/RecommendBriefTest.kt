package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendBriefTest {
    private fun rec(
        title: String = "Paper",
        description: String = "",
        lang: String? = "en",
        sourceType: String = "arxiv",
        matchTags: List<String> = emptyList(),
        externalId: String = "ext-1",
        url: String = "https://example.org/p",
        publishedAt: Long? = 1_700_000_000_000L,
        createdAt: Long = 1_700_000_000_000L,
    ) = Recommendation(
        id = 1, sourceId = 1, externalId = externalId, title = title, description = description,
        url = url, publishedAt = publishedAt, matchTags = matchTags, aiSummary = null,
        isRead = false, isStarred = false, importedToLibrary = false, createdAt = createdAt,
        sourceName = "arXiv", sourceType = sourceType, lang = lang,
    )

    private val abstractEn =
        "Lithium sulfur batteries suffer from polysulfide shuttling. However, the underlying mechanism remains unclear. " +
            "Herein, we develop a single-atom catalyst to address polysulfide shuttling in lithium sulfur cathodes. " +
            "The cell delivers 1280 mAh g-1 at 0.5 C and retains 91.5% capacity after 500 cycles."

    @Test
    fun sentenceSplitterProtectsAbbreviationsDecimalsAndUnits() {
        val text = "We used e.g. Li2S and 0.5 C at 25 °C vs. the control, as shown in Fig. 2. " +
            "The capacity reached 1280 mAh g-1 at 0.5 C. Results reveal a 91.5% retention after 500 cycles."
        val sentences = RecommendBrief.sentences(text)
        assertEquals(3, sentences.size)
        assertEquals(
            "We used e.g. Li2S and 0.5 C at 25 °C vs. the control, as shown in Fig. 2.",
            sentences[0],
        )
        assertTrue(sentences[1].startsWith("The capacity reached 1280 mAh g-1"))
        assertTrue(sentences[2].startsWith("Results reveal a 91.5% retention"))
        // et al. / i.e. / Eq. / Dr. / approx. 均不断句
        val more = RecommendBrief.sentences(
            "Smith et al. reported it, i.e. the best case (approx. 2.5 eV) in Eq. 1. Dr. Lee confirmed it."
        )
        assertEquals(2, more.size)
    }

    @Test
    fun purposeTierPrefersStrongClueAndReturnsNullWhenAbsent() {
        // Tier 1（remains unclear）优先于 Tier 2（we propose）
        val strong = "We propose a new catalyst. However, polysulfide shuttling remains a challenge. " +
            "The catalyst was prepared by pyrolysis. It shows high capacity."
        val strongResult = RecommendBrief.local(rec(description = strong + " Extra padding to exceed eighty characters easily here."))
        assertEquals(RecommendBriefKind.EXTRACT, strongResult.kind)
        assertTrue(strongResult.purpose!!.contains("remains a challenge"))

        // 没有任何目的线索 → purpose=null（绝不拿第一句凑数）
        val noClue = "The sample was heated at 500 °C for two hours. " +
            "The capacity was 1280 mAh g-1 at 0.5 C. " +
            "The retention was 91.5% after 500 cycles. " +
            "The material showed high stability and conductivity."
        val noClueResult = RecommendBrief.local(rec(description = noClue))
        assertNull(noClueResult.purpose)

        // Tier 2 明确研究意图
        val tier2 = "Batteries are widely used. " +
            "We investigate the interfacial mechanism of lithium sulfur cathodes using operando spectroscopy. " +
            "The results reveal faster kinetics and high capacity."
        val tier2Result = RecommendBrief.local(rec(description = tier2))
        assertTrue(tier2Result.purpose!!.contains("We investigate"))
    }

    @Test
    fun extractContentUsesMethodFirstAndLastResultSentenceAsExactSubstrings() {
        val result = RecommendBrief.local(rec(description = abstractEn))
        assertEquals(RecommendBriefKind.EXTRACT, result.kind)
        val sentences = RecommendBrief.sentences(abstractEn)
        assertTrue(sentences.any { result.content.contains(it.removeSuffix("…")) })
        // 方法首句 + 结果末句
        assertTrue(result.content.contains("Herein, we develop a single-atom catalyst"))
        assertTrue(result.content.contains("retains 91.5% capacity after 500 cycles"))
        assertTrue(result.content.length <= RecommendBrief.MAX_EXTRACT_CONTENT_CHARS)
        assertTrue(result.purpose!!.contains("remains unclear"))
        assertTrue(abstractEn.contains(result.purpose!!.removeSuffix("…")))
        assertFalse(result.content == result.purpose)
        assertNotNull(RecommendBrief.keywordsLine("Paper", abstractEn))
    }

    @Test
    fun longSentenceIsClampedAtBoundaryWithoutBreakingWords() {
        val longSentence = "Lithium sulfur battery " + "electrochemistry ".repeat(30) + "end."
        assertTrue(longSentence.length > 320)
        val clamped = RecommendBrief.clampText(longSentence, 320)
        assertTrue(clamped.length <= 321)
        assertTrue(clamped.endsWith("…"))
        val body = clamped.removeSuffix("…")
        assertFalse(body.endsWith("electrochemistr"))
        // 截断结果仍是原句前缀（仅追加省略号）
        assertTrue(longSentence.startsWith(body))
        val result = RecommendBrief.local(rec(description = longSentence))
        assertEquals(RecommendBriefKind.EXTRACT, result.kind)
        assertTrue(result.content.length <= 321)
        assertTrue(result.content.contains("…"))
    }

    @Test
    fun shortOrMissingAbstractBecomesHonestNoAbstract() {
        for (desc in listOf("", "Too short.", "a b c d e f g h i j")) {
            assertTrue(desc.length < 80)
            val result = RecommendBrief.local(rec(description = desc))
            assertEquals(RecommendBriefKind.NO_ABSTRACT, result.kind)
            assertEquals(RecommendBrief.NO_ABSTRACT_CONTENT, result.content)
            assertEquals("来源未提供摘要，无法判断具体内容；以下仅基于标题。", result.content)
            assertNull(result.purpose)
        }
        // 中文 <20 字（量子位 8–17 字）同样 no_abstract
        val qbit = RecommendBrief.local(rec(title = "量子位短讯", description = "今天发布的新模型", lang = "zh", sourceType = "rss"))
        assertEquals(RecommendBriefKind.NO_ABSTRACT, qbit.kind)
        assertNull(qbit.purpose)
    }

    @Test
    fun nativeChineseSourceExtractsHonestExcerptAndPurpose() {
        val desc = "本研究针对锂硫电池中多硫化物穿梭导致容量衰减的问题，采用单原子催化剂调控正极反应动力学。" +
            "结果表明，该催化剂能够显著抑制多硫化物穿梭。" +
            "在 0.5 C 下实现 1280 mAh g-1 容量，循环 500 次后保持 91.5% 容量。"
        val result = RecommendBrief.local(
            rec(title = "锂硫电池新进展", description = desc, lang = "zh", sourceType = "rss"),
        )
        assertEquals(RecommendBriefKind.NATIVE, result.kind)
        assertTrue(result.content.length <= 140)
        assertTrue(result.content.contains("本研究针对锂硫电池"))
        assertTrue(result.purpose!!.contains("针对"))
        assertTrue(desc.contains(result.purpose!!.removeSuffix("…")))
        // 资讯源无目的线索 → null
        val news = RecommendBrief.local(
            rec(
                title = "科技快讯",
                description = "今日发布新款手机，搭载更大电池与更快芯片，售价保持不变，将于下月开售，用户可关注官方渠道。",
                lang = "zh", sourceType = "rss",
            ),
        )
        assertEquals(RecommendBriefKind.NATIVE, news.kind)
        assertNull(news.purpose)
        // 中文学术源无目的线索 → null（UI 显示诚实提示）
        val academic = RecommendBrief.local(
            rec(
                title = "催化材料研究",
                description = "实验采用高温煅烧方法制备样品。表征结果显示材料具有较高比表面积。电化学测试得到较高容量。循环后结构保持稳定。",
                lang = "zh", sourceType = "arxiv",
            ),
        )
        assertEquals(RecommendBriefKind.NATIVE, academic.kind)
        assertNull(academic.purpose)
    }

    @Test
    fun keywordsLineAndReasonTextCoverAllCases() {
        val keywords = RecommendBrief.keywordsLine("Lithium sulfur battery", "single-atom catalyst polysulfide shuttle")
        assertNotNull(keywords)
        assertTrue(keywords!!.startsWith("涉及："))
        assertFalse(keywords.contains("数值："))
        assertNull(RecommendBrief.keywordsLine("plain title", "nothing here"))

        val titleHit = rec(
            title = "Lithium sulfur battery study", description = "other words",
            matchTags = listOf("锂硫电池", "电化学"),
        )
        val r1 = RecommendBrief.reasonText(titleHit, fromKeywordOverride = false)
        assertTrue(r1.contains("命中你收藏里的标签"))
        assertTrue(r1.contains("锂硫电池"))
        assertTrue(r1.contains("标题含"))
        assertTrue(r1.length <= 80)

        val descHit = rec(
            title = "A study", description = "lithium sulfur battery and electrochemistry",
            matchTags = listOf("锂硫电池"),
        )
        assertTrue(RecommendBrief.reasonText(descHit, false).contains("摘要提到"))

        val both = rec(
            title = "battery study", description = "battery capacity",
            matchTags = listOf("battery"),
        )
        val r2 = RecommendBrief.reasonText(both, fromKeywordOverride = true)
        assertTrue(r2.contains("命中你设置的关键词"))
        assertTrue(r2.contains("标题和摘要含"))

        val zero = RecommendBrief.reasonText(rec(matchTags = emptyList()), false)
        assertEquals("未命中你的标签，仅按发布时间与来源推荐", zero)
        // ≤80 字上限（多标签截断）
        val many = RecommendBrief.reasonText(
            rec(title = "x", description = "y", matchTags = listOf("超长标签一", "超长标签二", "超长标签三", "超长标签四")),
            false,
        )
        assertTrue(many.length <= 80)
    }

    @Test
    fun dedupeKeyPrefersDoiThenArxivThenNormalizedTitle() {
        assertEquals("doi:10.1000/abc-1", RecommendBrief.computeDedupeKey("T", "10.1000/ABC-1", "https://x.org"))
        assertEquals("doi:10.1000/abc-1", RecommendBrief.computeDedupeKey("T", "ext", "https://doi.org/10.1000/ABC-1"))
        assertEquals("arxiv:2612.12345", RecommendBrief.computeDedupeKey("T", "http://arxiv.org/abs/2612.12345v3", "https://arxiv.org/abs/2612.12345v3"))
        assertEquals("arxiv:2612.12345", RecommendBrief.computeDedupeKey("T", "2612.12345v1", "https://x.org"))
        assertEquals("title:lithiumsulfurbattery", RecommendBrief.computeDedupeKey("Lithium-Sulfur Battery!", "id-1", "https://x.org"))
        assertNull(RecommendBrief.computeDedupeKey("Short", "id-2", "https://x.org"))
    }

    @Test
    fun chineseBriefJudgeIsFriendlyToDenseChemicalNotation() {
        assertTrue(RecommendBrief.isChineseBrief("锂硫电池中多硫化物穿梭", 4))
        assertTrue(
            RecommendBrief.isChineseBrief(
                "Li2S/Co3O4 单原子催化剂在 0.5 C 下实现 1280 mAh g-1 容量并抑制多硫化物穿梭。",
                12,
            ),
        )
        assertFalse(RecommendBrief.isChineseBrief("纯英文内容 with some more english words and terms", 4))
        assertFalse(RecommendBrief.isChineseBrief("太短", 4))
        assertFalse(RecommendBrief.isChineseBrief("中文 two three four five six seven eight nine ten eleven twelve", 4))
    }

    @Test
    fun localOutputIsNeverMetadataConcatenationTitleRepeatOrBoilerplate() {
        val r = RecommendBrief.local(rec(title = "Lithium sulfur battery", description = abstractEn))
        assertFalse(r.content.contains("命中："))
        assertFalse(r.content.contains("数值："))
        assertFalse(r.content.contains("规则生成"))
        assertFalse(r.content.contains("导读："))
        assertFalse(r.content.contains("具有一定参考价值"))
        assertTrue(r.content != "Lithium sulfur battery")
        assertTrue(r.content != r.purpose)
        // 中文元数据拼接不会出现
        val zh = RecommendBrief.local(
            rec(title = "锂硫电池", description = "锂硫电池研究取得新进展，研究人员通过原位表征揭示了反应机理，并显著提升了循环稳定性。", lang = "zh"),
        )
        assertFalse(zh.content.contains("命中："))
        assertFalse(zh.content.contains("数值："))
    }

    @Test
    fun legacyBackfillOf200RowsIsFast() {
        // 预热 lazy 词表/正则
        RecommendZh.enrich(rec(title = "Warm up", description = abstractEn))
        val rows = (1..200).map { i ->
            rec(
                title = "Legacy paper $i",
                description = if (i % 3 == 0) longZhText() else abstractEn,
                lang = if (i % 3 == 0) "zh" else "en",
                externalId = "legacy-$i",
                url = "https://example.org/legacy/$i",
            )
        }
        val start = System.nanoTime()
        val enriched = rows.map { RecommendZh.enrich(it) }
        val elapsedMs = (System.nanoTime() - start) / 1_000_000.0
        assertTrue("all rows enriched", enriched.all { it.briefVersion == RecommendBrief.VERSION })
        assertTrue("200-row backfill took ${elapsedMs}ms", elapsedMs < 1000.0)
        println("BACKFILL_200_ROWS_MS=%.2f".format(elapsedMs))
    }

    private fun longZhText(): String =
        "本研究针对锂硫电池中多硫化物穿梭导致容量衰减的问题，采用单原子催化剂调控正极反应动力学。" +
            "结果表明，该催化剂能够显著抑制多硫化物穿梭，并在多次循环后保持较高容量。"

    @Test
    fun aiEligibilityUsesUniform80CharEffectiveAbstractBoundary() {
        val unitZh = "锂硫电池单原子催化剂抑制多硫化物穿梭并提升循环稳定性与容量保持率"
        fun zhDesc(len: Int): String {
            val sb = StringBuilder()
            while (sb.length < len) sb.append(unitZh)
            return sb.toString().take(len)
        }
        val unitEn = "battery catalyst lithium sulfur capacity retention stability study "
        fun enDesc(len: Int): String {
            val sb = StringBuilder()
            while (sb.length < len) sb.append(unitEn)
            return sb.toString().take(len)
        }
        for (len in listOf(19, 20, 79, 80)) {
            val r = rec(title = "锂硫电池研究", description = zhDesc(len), lang = "zh")
            val local = RecommendBrief.local(r)
            val enriched = RecommendZh.enrich(r)
            when {
                len < 20 -> assertEquals("len=$len", RecommendBriefKind.NO_ABSTRACT, local.kind)
                else -> assertEquals("len=$len", RecommendBriefKind.NATIVE, local.kind)
            }
            assertEquals("len=$len", 80, RecommendBrief.MIN_AI_ABSTRACT_CHARS)
            assertEquals("len=$len ai", len >= 80, RecommendBrief.canAttemptAi(enriched))
            assertEquals("len=$len manual", len >= 80, RecommendBrief.eligibleForManual(enriched))
        }
        for (len in listOf(79, 80)) {
            val r = rec(title = "Lithium sulfur battery", description = enDesc(len), lang = "en")
            val enriched = RecommendZh.enrich(r)
            assertEquals("en len=$len", len >= 80, RecommendBrief.canAttemptAi(enriched))
            assertEquals("en len=$len manual", len >= 80, RecommendBrief.eligibleForManual(enriched))
        }
        // 中文 20–79 字仍可本地摘录（NATIVE），但绝不进入自动/手动 AI
        val r79 = RecommendZh.enrich(rec(title = "锂硫电池研究", description = zhDesc(79), lang = "zh"))
        assertEquals(RecommendBriefKind.NATIVE, r79.briefKind)
        assertFalse(RecommendBrief.canAttemptAi(r79))
        assertFalse(RecommendBrief.eligibleForManual(r79))
    }

    @Test
    fun measurementNumbersExcludeIdentifiersChemicalFormulasAndUnitExponents() {
        val text = "arXiv:2612.41505v1 DOI 10.1000/abc.123 [12] Fig. 2 Table 1 (2024) " +
            "Li2S Co3O4 ACKS2 CO2 2D 3D g-1 cm-2; capacity 1280 mAh g-1 at 0.5 C after 500 cycles, 91.5%."
        assertEquals(setOf("1280", "0.5", "500", "91.5"), RecommendBrief.measurementNumbers(text))
        // 负值与普通测量值保留；年份/编号/URL 不保留
        assertEquals(
            setOf("0.42", "298", "25"),
            RecommendBrief.measurementNumbers("-0.42 eV at 298 K and 25 °C https://doi.org/10.1/x?y=7 [3] 2026"),
        )
        assertTrue(RecommendBrief.measurementNumbers("arXiv:2612.41505v1 Li2S Co3O4 ACKS2 2D").isEmpty())
        // 带空格的化学式（Ti 3 C 2、CuInO 2）同样不得把 2/3 当测量值；真实数值仍保留
        assertEquals(
            setOf("0.5", "1280"),
            RecommendBrief.measurementNumbers(
                "Ti 3 C 2 @CuInO 2 composite (CuInO2) delivers 1280 mAh g-1 at 0.5 V (XX 2).",
            ),
        )
    }

    @Test
    fun latexDisplayCleanupConvertsCommonArxivNotation() {
        assertEquals(
            "Fe²⁺ 与 Fe³⁺ 在 H₂O 中的 β 相",
            RecommendBrief.cleanLatexForDisplay(
                "$\\mathrm{Fe}^{2+}$ 与 $\\mathrm{Fe}^{3+}$ 在 H\$_2\$O 中的 \$\\beta\$ 相",
            ),
        )
        assertEquals(
            "a/b 与 √x 以及 Li⁺ 和 CO₂",
            RecommendBrief.cleanLatexForDisplay("\$\\frac{a}{b}\$ 与 \$\\sqrt{x}\$ 以及 Li^{+} 和 CO_{2}"),
        )
        assertEquals("普通原文不变", RecommendBrief.cleanLatexForDisplay("普通原文不变"))
        assertEquals(
            "E = mc², ≈ 3× 10⁸",
            RecommendBrief.cleanLatexForDisplay("E = mc^2, \\approx 3\\times 10^8"),
        )
    }
}
