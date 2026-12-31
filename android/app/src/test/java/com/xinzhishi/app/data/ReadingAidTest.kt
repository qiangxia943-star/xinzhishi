package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingAidTest {
    private val sampleJson = """
        {
          "summary": "K-MnO2 通过缺陷工程提升储能性能。",
          "core_insights": [
            "氧空位与层间 K+ 共同调节 Mn3+/Mn4+ 比例",
            "原位 XAS/XPS 可以直观反映反应机制",
            "氧空位与层间 K+ 共同调节 Mn3+/Mn4+ 比例"
          ],
          "quoted_insights": [
            {"quote": "氧空位是影响储能行为的关键", "explanation": "说明缺陷工程是性能提升的核心"},
            {"quote": "", "explanation": "空引用应被忽略"}
          ],
          "suggested_questions": ["为什么选择 K-MnO2？", "原位表征的优势是什么？"]
        }
    """.trimIndent()

    @Test
    fun parseValidJsonWithCodeFenceAndDedupe() {
        val fenced = "```json\n$sampleJson\n```"
        val result = ReadingAidParser.parse(fenced, fallbackSummary = "本地摘要")
        assertTrue(result is ReadingAidParseResult.Success)
        val aid = (result as ReadingAidParseResult.Success).aid
        assertEquals("K-MnO2 通过缺陷工程提升储能性能。", aid.summary)
        assertEquals(2, aid.keyPoints.size)
        assertEquals(1, aid.quotedInsights.size)
        assertEquals("氧空位是影响储能行为的关键", aid.quotedInsights[0].quote)
        assertEquals(2, aid.suggestedQuestions.size)
        assertEquals("为什么选择 K-MnO2？", aid.suggestedQuestions[0])
    }

    @Test
    fun parseWithoutSummaryFallsBackToLocalSummary() {
        val raw = """{"core_insights":["观点A"],"quoted_insights":[],"suggested_questions":[]}"""
        val result = ReadingAidParser.parse(raw, fallbackSummary = "本地摘要兜底")
        assertTrue(result is ReadingAidParseResult.Success)
        val aid = (result as ReadingAidParseResult.Success).aid
        assertEquals("本地摘要兜底", aid.summary)
        assertEquals(listOf("观点A"), aid.keyPoints)
        assertTrue(aid.quotedInsights.isEmpty())
    }

    @Test
    fun parseRejectsInvalidOrMissingCoreInsights() {
        assertTrue(ReadingAidParser.parse("not json") is ReadingAidParseResult.Error)
        assertTrue(ReadingAidParser.parse("```json\n{broken}\n```") is ReadingAidParseResult.Error)
        assertTrue(ReadingAidParser.parse("""{"quoted_insights":[]}""") is ReadingAidParseResult.Error)
        assertTrue(ReadingAidParser.parse("""{"core_insights":[]}""") is ReadingAidParseResult.Error)
        assertTrue(ReadingAidParser.parse("""[]""") is ReadingAidParseResult.Error)
        assertNull(ReadingAidParser.extractJsonObject("no braces here"))
        assertNotNull(ReadingAidParser.extractJsonObject("text {\"a\":1} tail"))
    }

    @Test
    fun cacheExpiresExactlyAfterSevenDays() {
        val generated = 1_700_000_000_000L
        assertEquals(generated + 7L * 24 * 60 * 60 * 1000, ReadingAidCachePolicy.expiresAt(generated))
        val aid = ReadingAid(
            articleId = 1L,
            summary = "s",
            keyPoints = listOf("p"),
            quotedInsights = emptyList(),
            suggestedQuestions = emptyList(),
            generatedAt = generated,
        )
        assertTrue(ReadingAidCachePolicy.isUsable(aid, generated + 1))
        assertTrue(ReadingAidCachePolicy.isUsable(aid, ReadingAidCachePolicy.expiresAt(generated) - 1))
        assertFalse(ReadingAidCachePolicy.isUsable(aid, ReadingAidCachePolicy.expiresAt(generated)))
        assertFalse(ReadingAidCachePolicy.isUsable(aid, ReadingAidCachePolicy.expiresAt(generated) + 10))
        assertTrue(ReadingAidCachePolicy.shouldRegenerate(null, generated))
        assertFalse(ReadingAidCachePolicy.shouldRegenerate(aid, generated + 60_000))
        assertFalse(aid.isExpired(generated + 60_000))
        assertTrue(aid.isExpired(generated + ReadingAid.CACHE_TTL_MS))
        // generated_at 非法的缓存视为不可用
        assertFalse(ReadingAidCachePolicy.isUsable(aid.copy(generatedAt = 0L), generated))
    }

    @Test
    fun qaHistoryAppendsAndCapsEntries() {
        var aid = ReadingAid(
            articleId = 2L,
            summary = "s",
            keyPoints = listOf("p"),
            quotedInsights = emptyList(),
            suggestedQuestions = emptyList(),
            generatedAt = 100L,
        )
        for (i in 1..25) {
            aid = aid.withQa("问题$i", "回答$i", 1000L + i)
        }
        assertEquals(20, aid.qaHistory.size)
        assertEquals("问题6", aid.qaHistory.first().question)
        assertEquals("问题25", aid.qaHistory.last().question)
        assertEquals("回答25", aid.qaHistory.last().answer)
    }

    @Test
    fun codecRoundTripsStringsQuotesAndQa() {
        val strings = listOf("含\"引号\"", "换行\n与\\反斜杠", "emoji 🚀 中文", "tab\t")
        val encodedStrings = ReadingAidCodec.encodeStrings(strings)
        assertEquals(strings, ReadingAidCodec.decodeStrings(encodedStrings))
        assertTrue(ReadingAidCodec.decodeStrings("not json").isEmpty())
        assertTrue(ReadingAidCodec.decodeStrings(null).isEmpty())

        val quotes = listOf(QuoteInsight("原文\"金句\"\n第二行", "解读：含\\与emoji ✨"))
        assertEquals(quotes, ReadingAidCodec.decodeQuotes(ReadingAidCodec.encodeQuotes(quotes)))
        assertTrue(ReadingAidCodec.decodeQuotes("{bad").isEmpty())

        val qa = listOf(QaEntry("为什么？", "因为「这样」\n更好", 123456L))
        assertEquals(qa, ReadingAidCodec.decodeQa(ReadingAidCodec.encodeQa(qa)))
        assertTrue(ReadingAidCodec.decodeQa("[]").isEmpty())
    }

    @Test
    fun promptsSendOnlyTitleSummaryTagsAndQuestion() {
        val user = ReadingAidPrompts.buildUser(
            title = "K-MnO₂ 的缺陷工程",
            summary = "氧空位与层间 K+ 的作用",
            tags = listOf("MnO2", "缺陷工程"),
        )
        assertTrue(user.contains("K-MnO₂ 的缺陷工程"))
        assertTrue(user.contains("氧空位与层间 K+ 的作用"))
        assertTrue(user.contains("MnO2、缺陷工程"))
        assertTrue(user.contains("core_insights"))
        assertTrue(user.contains("highlight_points"))
        assertTrue(user.contains("suggested_questions"))
        assertTrue(user.contains("AI 提炼"))
        assertFalse(user.contains("原文关键句"))
        assertFalse(user.contains("quoted_insights"))
        assertFalse(user.contains("\"quote\""))
        assertTrue(ReadingAidPrompts.SYSTEM.contains("不得假装逐字引用原文"))
        assertFalse(user.contains("mp.weixin.qq.com"))
        assertFalse(user.contains("sk-"))

        val qa = ReadingAidPrompts.buildQaUser("标题", "摘要", listOf("标签"), "为什么选择 K-MnO₂？")
        assertTrue(qa.contains("用户问题：为什么选择 K-MnO₂？"))
        assertTrue(qa.contains("文章标题：标题"))
        assertTrue(ReadingAidPrompts.buildQaSystem().contains("文章阅读助手"))
    }

    @Test
    fun parseNewHighlightPointsSchemaAndLegacyFallback() {
        val raw = """
            {
              "summary": "摘要",
              "core_insights": ["观点1"],
              "highlight_points": [
                {"point": "AI 提炼要点一", "explanation": "解读一"},
                {"quote": "兼容 point 缺失的旧字段", "explanation": "解读二"}
              ],
              "suggested_questions": ["问题1"]
            }
        """.trimIndent()
        val result = ReadingAidParser.parse(raw)
        assertTrue(result is ReadingAidParseResult.Success)
        val aid = (result as ReadingAidParseResult.Success).aid
        assertEquals(2, aid.quotedInsights.size)
        assertEquals("AI 提炼要点一", aid.quotedInsights[0].quote)
        assertEquals("兼容 point 缺失的旧字段", aid.quotedInsights[1].quote)
        // 旧格式 quoted_insights 仍可解析（兼容 v2.0 之前缓存/AI 返回）
        val legacy = ReadingAidParser.parse(sampleJson)
        assertTrue(legacy is ReadingAidParseResult.Success)
        assertEquals("氧空位是影响储能行为的关键", (legacy as ReadingAidParseResult.Success).aid.quotedInsights[0].quote)
    }

    @Test
    fun aiChatResponseExtractsContentAndRejectsMalformed() {
        val body = """{"id":"x","choices":[{"index":0,"message":{"role":"assistant","content":"回答内容"}}]}"""
        assertEquals("回答内容", AiChatResponse.extractContent(body))
        for (bad in listOf("not json", "{}", """{"choices":[]}""", """{"choices":[{"message":{}}]}""", """{"choices":[{"message":{"content":""}}]}""")) {
            var threw = false
            try {
                AiChatResponse.extractContent(bad)
            } catch (_: Exception) {
                threw = true
            }
            assertTrue("expected failure for $bad", threw)
        }
    }
}
