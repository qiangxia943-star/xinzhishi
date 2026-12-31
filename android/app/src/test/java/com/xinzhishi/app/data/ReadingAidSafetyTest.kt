package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingAidSafetyTest {
    private val qa1 = QaEntry("问题1", "回答1", 1000L)
    private val qa2 = QaEntry("问题2", "回答2", 2000L)

    private fun aid(
        qa: List<QaEntry> = emptyList(),
        summary: String = "旧摘要",
        generatedAt: Long = 10_000L,
    ) = ReadingAid(
        articleId = 7L,
        summary = summary,
        keyPoints = listOf("旧要点"),
        quotedInsights = listOf(QuoteInsight("旧要点句", "旧解读")),
        suggestedQuestions = listOf("旧问题建议"),
        qaHistory = qa,
        generatedAt = generatedAt,
        expiresAt = generatedAt + ReadingAid.CACHE_TTL_MS,
    )

    @Test
    fun regeneratePreservesAndMergesExistingQaHistory() {
        val existing = aid(qa = listOf(qa1))
        val incoming = aid(qa = listOf(qa2), summary = "新摘要", generatedAt = 20_000L)
        val merged = ReadingAidHistoryPolicy.mergeGenerated(existing, incoming)
        assertEquals("新摘要", merged.summary)
        assertEquals(listOf(qa1, qa2), merged.qaHistory)
        // 新生成内容为空历史时也保留旧历史
        val incomingEmpty = aid(qa = emptyList(), summary = "再生成", generatedAt = 30_000L)
        val merged2 = ReadingAidHistoryPolicy.mergeGenerated(existing, incomingEmpty)
        assertEquals(listOf(qa1), merged2.qaHistory)
        assertEquals("再生成", merged2.summary)
        // 相同问答重复合并去重
        val dup = ReadingAidHistoryPolicy.mergeQaHistory(listOf(qa1), listOf(qa1, qa2))
        assertEquals(listOf(qa1, qa2), dup)
        // 上限 20 条
        for (i in 1..25) {
            // build via appendQa
        }
        var hist = emptyList<QaEntry>()
        for (i in 1..25) hist = ReadingAidHistoryPolicy.appendQa(hist, QaEntry("q$i", "a$i", i.toLong()))
        assertEquals(20, hist.size)
        assertEquals("q6", hist.first().question)
        assertEquals("q25", hist.last().question)
    }

    @Test
    fun metadataEditInvalidatesGeneratedContentButKeepsQaHistory() {
        val existing = aid(qa = listOf(qa1, qa2))
        val invalidated = ReadingAidHistoryPolicy.invalidateGenerated(existing)
        assertEquals("", invalidated.summary)
        assertTrue(invalidated.keyPoints.isEmpty())
        assertTrue(invalidated.quotedInsights.isEmpty())
        assertTrue(invalidated.suggestedQuestions.isEmpty())
        assertEquals(0L, invalidated.generatedAt)
        assertEquals(0L, invalidated.expiresAt)
        assertEquals(listOf(qa1, qa2), invalidated.qaHistory)
        assertFalse(ReadingAidHistoryPolicy.hasGeneratedContent(invalidated))
        // 失效后再次生成：新内容 + 保留的历史
        val regenerated = ReadingAidHistoryPolicy.mergeGenerated(
            invalidated,
            aid(qa = emptyList(), summary = "新摘要", generatedAt = 50_000L),
        )
        assertEquals("新摘要", regenerated.summary)
        assertEquals(listOf(qa1, qa2), regenerated.qaHistory)
    }

    @Test
    fun concurrentGenerateAndQaMergeColumnwise() {
        // 场景 A：追问先写入（基于旧行），随后生成到达 → 生成按列合并必须保留新追问
        val base = aid(qa = listOf(qa1))
        val afterAsk = base.copy(qaHistory = ReadingAidHistoryPolicy.appendQa(base.qaHistory, qa2))
        val generated = aid(qa = emptyList(), summary = "并发生成摘要", generatedAt = 60_000L)
        val mergedA = ReadingAidHistoryPolicy.mergeGenerated(afterAsk, generated)
        assertEquals("并发生成摘要", mergedA.summary)
        assertEquals(listOf(qa1, qa2), mergedA.qaHistory)

        // 场景 B：生成先写入，随后追问只更新 qa_history → 生成内容与新问答都在
        val generatedFirst = ReadingAidHistoryPolicy.mergeGenerated(base, generated)
        val afterAskB = generatedFirst.copy(qaHistory = ReadingAidHistoryPolicy.appendQa(generatedFirst.qaHistory, qa2))
        assertEquals("并发生成摘要", afterAskB.summary)
        assertEquals(listOf(qa1, qa2), afterAskB.qaHistory)
    }

    @Test
    fun writeGuardRejectsStaleGenerationOrMissingArticle() {
        assertEquals(ReadingAidWriteDecision.WRITE, ReadingAidHistoryPolicy.decideWrite(true, 3L, 3L))
        assertEquals(ReadingAidWriteDecision.REJECT_STALE, ReadingAidHistoryPolicy.decideWrite(true, 2L, 3L))
        assertEquals(ReadingAidWriteDecision.REJECT_ARTICLE_MISSING, ReadingAidHistoryPolicy.decideWrite(false, 3L, 3L))
        // 文章不存在优先于代次（两者都拒绝）
        assertEquals(ReadingAidWriteDecision.REJECT_ARTICLE_MISSING, ReadingAidHistoryPolicy.decideWrite(false, 2L, 3L))
        val staleMsg = ReadingAidHistoryPolicy.writeRejectionMessage(ReadingAidWriteDecision.REJECT_STALE)
        val missingMsg = ReadingAidHistoryPolicy.writeRejectionMessage(ReadingAidWriteDecision.REJECT_ARTICLE_MISSING)
        assertNotNull(staleMsg)
        assertNotNull(missingMsg)
        assertTrue(staleMsg!!.contains("数据已清空"))
        assertTrue(missingMsg!!.contains("文章已不存在"))
        assertEquals(null, ReadingAidHistoryPolicy.writeRejectionMessage(ReadingAidWriteDecision.WRITE))
    }

    @Test
    fun unverifiedOutputIsLabeledAiExtractedNeverOriginalQuote() {
        val point = "氧空位与层间 K+ 共同调节储能行为"
        // 无正文 / null / 空正文 → 只能标 AI 提炼要点
        assertEquals("AI 提炼要点", ReadingAidLabelPolicy.labelFor(point, null))
        assertEquals("AI 提炼要点", ReadingAidLabelPolicy.labelFor(point, ""))
        assertEquals("AI 提炼要点", ReadingAidLabelPolicy.labelFor(point, "正文中没有这句话"))
        assertEquals("AI 提炼要点", ReadingAidLabelPolicy.labelFor(point, "氧空位与层间 K+ 共同调节储能")) // 非完整逐字命中
        // 仅当正文逐字包含时才可标原文引用
        assertEquals("原文引用", ReadingAidLabelPolicy.labelFor(point, "前言。$point 后记"))
        assertEquals("AI 提炼要点", ReadingAidLabelPolicy.labelFor("  ", "任何正文"))
    }

    @Test
    fun cacheReadErrorKeepsRowAndHistoryInsteadOfDeletingOrOverwriting() {
        // 读异常：无论是否找到/是否可用，都必须保留整行（含 qa_history），禁止当成缺行删除
        assertEquals(
            ReadingAidReadAction.KEEP_ROW_ON_ERROR,
            ReadingAidReadPolicy.decide(readFailed = true, found = false, usable = false, hasQaHistory = false),
        )
        assertEquals(
            ReadingAidReadAction.KEEP_ROW_ON_ERROR,
            ReadingAidReadPolicy.decide(readFailed = true, found = true, usable = true, hasQaHistory = true),
        )
        // 真正缺行（非读异常）才允许删除空删除
        assertEquals(
            ReadingAidReadAction.DELETE_ROW,
            ReadingAidReadPolicy.decide(readFailed = false, found = false, usable = false, hasQaHistory = false),
        )
        // 可用缓存直接使用
        assertEquals(
            ReadingAidReadAction.USE_CACHED,
            ReadingAidReadPolicy.decide(readFailed = false, found = true, usable = true, hasQaHistory = true),
        )
        // 失效/过期但有问答历史：仅清生成列保留历史
        assertEquals(
            ReadingAidReadAction.PURGE_GENERATED_KEEP_HISTORY,
            ReadingAidReadPolicy.decide(readFailed = false, found = true, usable = false, hasQaHistory = true),
        )
        // 失效且无历史才可删行
        assertEquals(
            ReadingAidReadAction.DELETE_ROW,
            ReadingAidReadPolicy.decide(readFailed = false, found = true, usable = false, hasQaHistory = false),
        )
    }
}
