package com.xinzhishi.app.data

import com.xinzhishi.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/** OpenAI 兼容 Chat Completions 调用（只发送必要的文章标题/摘要/标签/问题，不发送 API Key 到任何日志） */
class AiChatClient(private val baseClient: OkHttpClient) {
    @Throws(AiCallException::class)
    fun chat(
        config: AiConfig,
        system: String,
        user: String,
        temperature: Double = 0.4,
        timeoutSeconds: Long = 30L,
    ): String {
        if (!config.isReady) throw AiCallException("未配置 AI 服务")
        val endpoint = AiApi.chatEndpoint(config.baseUrl)
        if (endpoint.isBlank()) throw AiCallException("AI Base URL 无效")
        AiEndpointPolicy.errorMessage(
            AiEndpointPolicy.validateEndpointUrl(endpoint, debugBuild = BuildConfig.DEBUG),
        )?.let { throw AiCallException(it) }
        val payload = JSONObject().apply {
            put("model", config.model)
            put("temperature", temperature)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", system)
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", user)
                })
            })
        }.toString()
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        val callClient = baseClient.newBuilder()
            .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .build()
        try {
            callClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw AiCallException(AiErrorMapper.httpMessage(resp.code))
                }
                val body = resp.body ?: throw AiCallException("AI 返回内容为空")
                val bounded = readBoundedBody(body)
                return try {
                    AiChatResponse.extractContent(bounded)
                } catch (e: Exception) {
                    throw AiCallException(e.message ?: "AI 返回内容异常")
                }
            }
        } catch (e: AiCallException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw AiCallException("AI 请求超时，请稍后重试")
        } catch (e: InterruptedIOException) {
            throw AiCallException("AI 请求超时，请稍后重试")
        } catch (e: Exception) {
            throw AiCallException(AiErrorMapper.networkMessage(e))
        }
    }

    /** 流式读取 AI 响应体并强制 256KB 上限，防止超大响应整包读入导致 OOM */
    private fun readBoundedBody(body: okhttp3.ResponseBody): String {
        val declared = body.contentLength()
        if (declared > MAX_RESPONSE_BYTES) {
            throw AiCallException("AI 响应过大（超过 256KB），已拒绝")
        }
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        body.byteStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_RESPONSE_BYTES) {
                    throw AiCallException("AI 响应过大（超过 256KB），已拒绝")
                }
                out.write(buf, 0, n)
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    companion object {
        const val MAX_RESPONSE_BYTES = 256 * 1024
    }
}

class AiCallException(message: String) : Exception(message)

sealed class ReadingAidResult {
    data class Success(val aid: ReadingAid) : ReadingAidResult()
    data object NoConfig : ReadingAidResult()
    data class Failure(val message: String, val fallbackSummary: String) : ReadingAidResult()
}

sealed class QaResult {
    data class Success(val aid: ReadingAid, val answer: String) : QaResult()
    data object NoConfig : QaResult()
    data class Failure(val message: String) : QaResult()
}

sealed class DigestAiResult {
    data class Success(val record: DigestRecord) : DigestAiResult()
    data object NoConfig : DigestAiResult()
    data class Failure(val message: String) : DigestAiResult()
}

/**
 * AI 帮读 / 问答 / 定期汇总 AI 总结。
 * 结果全部缓存到 SQLite（reading_aids / summaries），7 天过期；无 Key 或请求失败返回结构化降级结果，不崩溃。
 */
class ReadingAidManager(
    private val repo: ArticleRepository,
    client: OkHttpClient,
) {
    private val chat = AiChatClient(client)

    suspend fun generate(
        article: Article,
        config: AiConfig,
        now: Long = System.currentTimeMillis(),
    ): ReadingAidResult {
        if (!config.isReady) return ReadingAidResult.NoConfig
        val fallback = article.summary.ifBlank { "暂无摘要" }
        val expectedVersion = ArticleRepository.currentDataVersion()
        return try {
            val content = withContext(Dispatchers.IO) {
                chat.chat(
                    config = config,
                    system = ReadingAidPrompts.SYSTEM,
                    user = ReadingAidPrompts.buildUser(article.title, article.summary, article.tags),
                    temperature = 0.35,
                    timeoutSeconds = 30L,
                )
            }
            when (val parsed = ReadingAidParser.parse(content, fallbackSummary = article.summary)) {
                is ReadingAidParseResult.Error -> ReadingAidResult.Failure(parsed.message, fallback)
                is ReadingAidParseResult.Success -> {
                    val aid = ReadingAid(
                        articleId = article.id,
                        summary = parsed.aid.summary.ifBlank { fallback },
                        keyPoints = parsed.aid.keyPoints,
                        quotedInsights = parsed.aid.quotedInsights,
                        suggestedQuestions = parsed.aid.suggestedQuestions,
                        qaHistory = emptyList(),
                        generatedAt = now,
                        expiresAt = ReadingAidCachePolicy.expiresAt(now),
                    )
                    when (val wr = repo.saveGeneratedReadingAid(aid, expectedVersion)) {
                        is ArticleRepository.ReadingAidWriteResult.Saved -> ReadingAidResult.Success(wr.aid)
                        ArticleRepository.ReadingAidWriteResult.Stale -> ReadingAidResult.Failure(
                            ReadingAidHistoryPolicy.writeRejectionMessage(ReadingAidWriteDecision.REJECT_STALE)
                                ?: "数据已清空，本次 AI 结果未保存",
                            fallback,
                        )
                    ArticleRepository.ReadingAidWriteResult.ArticleMissing -> ReadingAidResult.Failure(
                        ReadingAidHistoryPolicy.writeRejectionMessage(ReadingAidWriteDecision.REJECT_ARTICLE_MISSING)
                            ?: "文章已不存在，本次 AI 结果未保存",
                        fallback,
                    )
                    ArticleRepository.ReadingAidWriteResult.StorageError -> ReadingAidResult.Failure(
                        "读取 AI 帮读缓存失败，本次结果未保存；已保留原有问答历史",
                        fallback,
                    )
                    }
                }
            }
        } catch (e: Exception) {
            ReadingAidResult.Failure(e.message ?: "AI 帮读生成失败", fallback)
        }
    }

    suspend fun ask(
        article: Article,
        question: String,
        config: AiConfig,
        existing: ReadingAid?,
        now: Long = System.currentTimeMillis(),
    ): QaResult {
        if (!config.isReady) return QaResult.NoConfig
        val q = question.trim()
        if (q.isEmpty()) return QaResult.Failure("请输入问题")
        val expectedVersion = ArticleRepository.currentDataVersion()
        return try {
            val answer = withContext(Dispatchers.IO) {
                chat.chat(
                    config = config,
                    system = ReadingAidPrompts.buildQaSystem(),
                    user = ReadingAidPrompts.buildQaUser(article.title, article.summary, article.tags, q),
                    temperature = 0.5,
                    timeoutSeconds = 25L,
                )
            }
            val cleaned = cleanAssistantText(answer)
            when (val wr = repo.appendReadingAidQa(article.id, q, cleaned, now, expectedVersion)) {
                is ArticleRepository.ReadingAidWriteResult.Saved -> {
                    val stored = wr.aid
                    // 若并发/元数据编辑导致生成列为空，但界面仍持有有效帮读内容，则只为界面展示合并，不写回覆盖 DB
                    val display = if (!ReadingAidHistoryPolicy.hasGeneratedContent(stored) &&
                        existing != null && ReadingAidHistoryPolicy.hasGeneratedContent(existing)
                    ) {
                        stored.copy(
                            summary = existing.summary,
                            keyPoints = existing.keyPoints,
                            quotedInsights = existing.quotedInsights,
                            suggestedQuestions = existing.suggestedQuestions,
                            generatedAt = existing.generatedAt,
                            expiresAt = existing.expiresAt,
                        )
                    } else {
                        stored
                    }
                    QaResult.Success(display, cleaned)
                }
                ArticleRepository.ReadingAidWriteResult.Stale -> QaResult.Failure(
                    ReadingAidHistoryPolicy.writeRejectionMessage(ReadingAidWriteDecision.REJECT_STALE)
                        ?: "数据已清空，本次 AI 结果未保存",
                )
                ArticleRepository.ReadingAidWriteResult.ArticleMissing -> QaResult.Failure(
                    ReadingAidHistoryPolicy.writeRejectionMessage(ReadingAidWriteDecision.REJECT_ARTICLE_MISSING)
                        ?: "文章已不存在，本次 AI 结果未保存",
                )
                ArticleRepository.ReadingAidWriteResult.StorageError -> QaResult.Failure(
                    "读取 AI 帮读缓存失败，本次问答未保存；已保留原有问答历史",
                )
            }
        } catch (e: Exception) {
            QaResult.Failure(e.message ?: "AI 问答失败")
        }
    }

    suspend fun generateDigest(
        digest: DigestData,
        config: AiConfig,
        now: Long = System.currentTimeMillis(),
    ): DigestAiResult {
        if (!config.isReady) return DigestAiResult.NoConfig
        return try {
            val content = withContext(Dispatchers.IO) {
                chat.chat(
                    config = config,
                    system = DIGEST_SYSTEM,
                    user = buildDigestPrompt(digest),
                    temperature = 0.5,
                    timeoutSeconds = 35L,
                )
            }
            val summary = parseDigestResponse(content)
            if (summary.isBlank()) return DigestAiResult.Failure("AI 未返回有效总结")
            val record = DigestRecord(
                summaryType = digest.type.key,
                year = digest.year,
                weekOfYear = digest.weekKey,
                month = digest.monthKey,
                articleCount = digest.totalCount,
                readCount = digest.readCount,
                starredCount = digest.starredCount,
                hotTagsJson = DigestCalculator.encodeHotTags(digest.hotTags),
                generatedSummary = summary,
                generatedAt = now,
                contentFingerprint = digest.contentFingerprint,
            )
            repo.saveDigestRecord(record)
            DigestAiResult.Success(record)
        } catch (e: Exception) {
            DigestAiResult.Failure(e.message ?: "AI 总结生成失败")
        }
    }

    private fun cleanAssistantText(raw: String): String {
        var text = raw.trim()
        if (text.startsWith("```")) {
            text = text.removePrefix("```markdown").removePrefix("```md").removePrefix("```").trim()
            if (text.endsWith("```")) text = text.dropLast(3).trim()
        }
        return text.ifBlank { "AI 未返回有效回答" }
    }

    private fun parseDigestResponse(raw: String): String {
        val cleaned = cleanAssistantText(raw)
        val jsonText = ReadingAidParser.extractJsonObject(cleaned)
        if (jsonText != null) {
            try {
                val root = MiniJson.parse(jsonText) as? Map<*, *>
                if (root != null) {
                    val title = (root["title"] as? String)?.trim().orEmpty()
                    val content = (root["content"] as? String)?.trim().orEmpty()
                    if (content.isNotEmpty()) {
                        return if (title.isNotEmpty()) "$title\n$content" else content
                    }
                }
            } catch (_: Exception) {
            }
        }
        return cleaned
    }

    companion object {
        const val DIGEST_SYSTEM =
            "你是知识管理助手，为用户生成学术阅读汇总。请只输出一个 JSON 对象，格式：" +
                "{\"title\":\"周报标题\",\"content\":\"200字以内总结\",\"highlights\":[\"精选1\",\"精选2\"]}，" +
                "不要输出代码块或任何解释。"

        fun buildDigestPrompt(digest: DigestData): String {
            val listText = digest.articles.take(20).joinToString("\n") { a ->
                val tags = if (a.tags.isEmpty()) "无" else a.tags.joinToString("、")
                "- ${a.title.trim().take(40)}（标签：${tags.take(40)}）"
            }.ifBlank { "- 无" }
            val period = if (digest.type == DigestType.WEEKLY) "本周" else "本月"
            return buildString {
                append("请为我生成${digest.type.label}：${digest.label}。\n")
                append("用户${period}收藏了 ${digest.totalCount} 篇文章，其中 ${digest.readCount} 篇已读、${digest.starredCount} 篇星标。\n")
                append("文章列表：\n")
                append(listText)
                append("\n\n请生成 200 字以内总结，包括：1) 主要话题与趋势；2) 值得精读的 1-2 篇理由；3) 下一步阅读建议。")
            }
        }
    }
}
